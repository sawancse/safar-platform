package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.dto.StorefrontBookingRequest;
import com.safar.services.entity.ApplianceRentalAttributes;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.ServiceItem;
import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.ServiceListingAvailability;
import com.safar.services.entity.TentHouseAttributes;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.ServiceListingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.PartnerVendorRepository;
import com.safar.services.repository.ServiceItemRepository;
import com.safar.services.repository.ServiceListingAvailabilityRepository;
import com.safar.services.repository.ServiceListingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Vendor-managed bookings: a customer books a specific vendor's storefront.
 *
 * Lifecycle (reuses event_bookings + event_booking_vendor):
 *   book()      → booking CONFIRMED (customer pays advance next), vendor row ASSIGNED/STOREFRONT
 *   advance paid → respond_by = now + N h (EventBookingService.markAdvancePaid)
 *   accept()    → vendor row CONFIRMED — vendor owns the job
 *   decline() / no response by respond_by
 *               → vendor row CANCELLED; booking stays paid with no active vendor, so it
 *                 falls back to the platform-managed flow (open-inquiry pool + admin assign)
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class StorefrontBookingService {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final int MAX_DAYS_AHEAD = 365;
    private static final int MAX_RENTAL_DAYS = 60;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String REF_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";

    /** Hours the vendor has to answer (a paid booking, or a REQUEST_FIRST request). */
    @org.springframework.beans.factory.annotation.Value("${services.direct-booking.respond-hours:12}")
    private long respondHours = 12;

    private final ServiceListingRepository listingRepo;
    private final ServiceItemRepository itemRepo;
    private final ServiceListingAvailabilityRepository availabilityRepo;
    private final PartnerVendorRepository partnerVendorRepo;
    private final EventBookingRepository eventRepo;
    private final EventBookingVendorRepository assignmentRepo;
    private final CommissionRateService commissionRateService;
    private final EventBookingService eventBookingService;
    private final VenueCalendar venueCalendar;

    // ── Customer: book ──────────────────────────────────────

    @Transactional
    public EventBooking book(UUID customerId, UUID listingId, StorefrontBookingRequest req) {
        ServiceListing listing = listingRepo.findById(listingId)
                .orElseThrow(() -> new IllegalArgumentException("Vendor not found"));
        if (listing.getStatus() != ServiceListingStatus.VERIFIED) {
            throw new IllegalStateException("This vendor isn't taking bookings right now");
        }
        if (listing.getVendorUserId().equals(customerId)) {
            throw new IllegalArgumentException("You can't book your own listing");
        }
        if (listing instanceof com.safar.services.entity.VenueAttributes) {
            throw new IllegalArgumentException("Book this venue from its page — pick a date, session and menu");
        }
        if (listing instanceof com.safar.services.entity.CookAttributes) {
            throw new IllegalArgumentException("Book this cook from the cook's page");
        }
        boolean noItemsSent = req.items() == null || req.items().isEmpty();
        if (isBlank(req.venueAddress())) throw new IllegalArgumentException("Delivery / venue address is required");
        if (isBlank(req.customerName()) || isBlank(req.customerPhone())) {
            throw new IllegalArgumentException("Your name and phone number are required");
        }

        // Items: server-side lookup, client only supplies ids + qty
        List<StorefrontBookingRequest.Line> sent = noItemsSent ? List.of() : req.items();
        Map<UUID, Integer> requested = StorefrontPricing.merge(
                sent.stream().map(StorefrontBookingRequest.Line::itemId).toList(),
                sent.stream().map(StorefrontBookingRequest.Line::qty).toList());
        Map<UUID, ServiceItem> items = itemRepo.findByServiceListingId(listingId).stream()
                .collect(Collectors.toMap(ServiceItem::getId, Function.identity()));
        // Vendors with nothing listed work on a quote basis: the customer describes the job, the vendor prices it.
        boolean quoteOnly = noItemsSent;
        if (quoteOnly) QuoteOnlyRules.check(listing.getServiceType(), items.values(), req.notes());
        // Per-item choices (genre, sound, arrival time, songs) — first non-null wins for duplicate ids.
        Map<UUID, Map<String, String>> choices = new LinkedHashMap<>();
        for (StorefrontBookingRequest.Line ln : sent) {
            if (ln != null && ln.itemId() != null && ln.choices() != null) choices.putIfAbsent(ln.itemId(), ln.choices());
        }

        // Occasion (any type) + tent house details
        String occasion = EventDetails.occasion(req.occasion());
        TentHouseAttributes tent = listing instanceof TentHouseAttributes t ? t : null;
        List<String> functions = tent != null ? EventDetails.tentFunctions(req.functions()) : null;
        Map<String, Object> site = tent != null ? EventDetails.tentSite(req.site()) : null;
        // Carpenters / interior designers: what the job is, so the vendor knows what to measure
        boolean siteVisitType = SiteVisitRules.isSiteVisitType(listing.getServiceType());
        Map<String, Object> job = siteVisitType ? SiteVisitRules.cleanJob(req.job()) : null;
        if (siteVisitType) SiteVisitRules.requireJobDescription(req.notes());

        // Dates + lead time
        boolean rental = "APPLIANCE_RENTAL".equals(listing.getServiceType());
        boolean multiDay = rental || tent != null;
        LocalDate start = req.startDate();
        if (start == null) {
            throw new IllegalArgumentException(rental ? "Delivery date is required" : tent != null ? "Setup date is required" : "Date is required");
        }
        LocalDate end = multiDay ? (req.endDate() != null ? req.endDate() : start) : start;
        if (end.isBefore(start)) {
            throw new IllegalArgumentException(tent != null ? "Removal date can't be before the setup date"
                    : "Pickup date can't be before the delivery date");
        }
        EventDetails.TentDays tentDays = tent != null
                ? EventDetails.tentDays(start, end, tent.getIncludedDays(), tent.getExtraDayRupees()) : null;

        LocalDate today = LocalDate.now(IST);
        int leadHours = leadTimeHours(listing, requested.keySet(), items);
        LocalDate earliest = today.plusDays((leadHours + 23) / 24);
        if (start.isBefore(earliest)) {
            throw new IllegalArgumentException("This vendor needs " + leadHours
                    + "h notice — the earliest date is " + earliest);
        }
        if (start.isAfter(today.plusDays(MAX_DAYS_AHEAD))) {
            throw new IllegalArgumentException("Bookings can be made up to a year ahead");
        }
        int units = rental ? StorefrontPricing.rentalDays(start, end) : 1;
        if (units > MAX_RENTAL_DAYS) throw new IllegalArgumentException("Rentals can be at most " + MAX_RENTAL_DAYS + " days");
        if (rental && listing instanceof ApplianceRentalAttributes ar
                && ar.getMinRentalDays() != null && units < ar.getMinRentalDays()) {
            throw new IllegalArgumentException("Minimum rental is " + ar.getMinRentalDays() + " day(s)");
        }

        // Service area
        ServiceCoverage.Result cov = ServiceCoverage.check(listing, req.city(), req.pincode());
        switch (cov.status()) {
            case NOT_SERVED -> throw new IllegalArgumentException(cov.message() + ". Pick another vendor or use the BhramanKaro catalog.");
            case NEED_LOCATION -> throw new IllegalArgumentException(cov.message());
            default -> { /* SERVED or ON_REQUEST (outstation) are bookable */ }
        }

        // Vendor's blackout dates
        for (ServiceListingAvailability a : availabilityRepo.findByServiceListingIdAndDateBetweenOrderByDate(listingId, start, end)) {
            if ("BLACKOUT".equalsIgnoreCase(a.getStatus())) {
                throw new IllegalArgumentException("The vendor is unavailable on " + a.getDate() + " — pick other dates");
            }
        }

        PartnerVendor vendor = partnerVendorRepo.findByServiceListingId(listingId)
                .or(() -> partnerVendorRepo.findAllByUserId(listing.getVendorUserId()).stream().findFirst())
                .orElseThrow(() -> new IllegalStateException("This vendor isn't set up to take bookings yet"));

        java.math.BigDecimal commissionRate = commissionRateService.effectiveRate(listing);
        StorefrontPricing.Quote q = quoteOnly
                ? new StorefrontPricing.Quote(List.of(), units, 0, 0, 0, 0, 0)
                : StorefrontPricing.quote(requested, items, units, commissionRate, listing.getServiceType(), choices);
        // Tent houses: package price covers includedDays; each extra day is added on top.
        StorefrontPricing.Split amounts = !quoteOnly && tentDays != null && tentDays.extraPaise() > 0
                ? StorefrontPricing.split(q.totalPaise() + tentDays.extraPaise(), commissionRate)
                : new StorefrontPricing.Split(q.totalPaise(), q.advancePaise(), q.balancePaise(),
                        q.platformFeePaise(), q.vendorPayoutPaise());
        Map<String, Object> extras = new LinkedHashMap<>();
        if (occasion != null) extras.put("occasion", occasion);
        if (tent != null) extras.put("tent", tentDetails(functions, site, start, end, tentDays));
        if (job != null) extras.put("job", job);
        if (quoteOnly) extras.put("quoteOnly", true);
        // Appliance rentals: refundable deposit per item, charged with the advance and held by the platform.
        DepositService.Deposit deposit = listing instanceof ApplianceRentalAttributes
                ? DepositService.compute(requested, items) : DepositService.Deposit.NONE;

        // REQUEST_FIRST vendors review the request (and may revise the price) before the customer pays.
        // Quote-only requests have no price yet, so they always go to the vendor first.
        boolean request = quoteOnly || listing.requestFirst();
        String menuType = EventBookingService.mapListingTypeToMenuType(listing.getServiceType());
        EventBooking booking = EventBooking.builder()
                .bookingRef(generateRef())
                .customerId(customerId)
                .chefName(listing.getBusinessName())
                .customerName(req.customerName().trim())
                .customerPhone(req.customerPhone().trim())
                .customerEmail(trimOrNull(req.customerEmail()))
                .eventType(listing.getServiceType())
                .eventDate(start)
                .eventTime(isBlank(req.eventTime()) ? "09:00" : req.eventTime().trim())
                .durationHours(rental ? units * 24 : tentDays != null ? tentDays.days() * 24 : 4)
                .venueAddress(req.venueAddress().trim())
                .city(trimOrNull(req.city()) != null ? req.city().trim() : listing.getHomeCity())
                .pincode(trimOrNull(req.pincode()))
                .serviceListingId(listingId)
                .guestCount(site != null && site.get("guests") instanceof Integer g ? g : 1)
                .menuDescription(menuDescription(menuType, listing, q, amounts, start, end, cov, request, deposit, extras))
                .pricePerPlatePaise(0L)
                .totalFoodPaise(0L)
                .otherAddonsPaise(amounts.totalPaise())
                .totalAmountPaise(amounts.totalPaise())
                .advanceAmountPaise(amounts.advancePaise() + deposit.totalPaise())   // deposit rides with the advance
                .balanceAmountPaise(amounts.balancePaise())
                .depositPaise(deposit.totalPaise() > 0 ? deposit.totalPaise() : null)
                .depositStatus(deposit.totalPaise() > 0 ? DepositService.UNPAID : null)
                .platformFeePaise(amounts.platformFeePaise())
                .chefEarningsPaise(amounts.vendorPayoutPaise())
                .standardCommissionPct(commissionRateService.standardIfOwnRate(listing))
                .specialRequests(trimOrNull(req.notes()))
                // PAY_ADVANCE: fixed vendor price → no quote step; customer pays the advance next.
                // REQUEST_FIRST: INQUIRY until the vendor accepts (CONFIRMED = payment link live).
                .status(request ? EventBookingStatus.INQUIRY : EventBookingStatus.CONFIRMED)
                .confirmedAt(request ? null : OffsetDateTime.now())
                .startJobOtp(request ? null : String.format("%04d", RANDOM.nextInt(10000)))
                .build();
        EventBooking saved = eventRepo.save(booking);

        assignmentRepo.save(EventBookingVendor.builder()
                .eventBookingId(saved.getId())
                .vendorId(vendor.getId())
                .status(VendorAssignmentStatus.ASSIGNED)
                .source(EventBookingVendor.SOURCE_STOREFRONT)
                .assignedAt(OffsetDateTime.now())
                // A request pages the vendor right away; a pay-first booking only once paid.
                .respondBy(request ? ReplyDeadline.of(OffsetDateTime.now(), respondHours, start, booking.getEventTime()) : null)
                .payoutPaise(amounts.vendorPayoutPaise())
                .adminNotes((request ? "Booking request" : "Booked directly") + " from storefront /" + listing.getVendorSlug())
                .build());

        log.info("Storefront {} {} ref={} listing={} vendor={} customer={} total={} units={}",
                request ? "request" : "booking", saved.getId(), saved.getBookingRef(), listingId,
                vendor.getId(), customerId, amounts.totalPaise(), units);
        eventBookingService.publish("event.booking.created", saved);
        return saved;
    }

    // ── Vendor: accept / decline ────────────────────────────

    @Transactional
    public EventBookingVendor accept(UUID vendorUserId, UUID bookingId) {
        return accept(vendorUserId, bookingId, null, null);
    }

    /**
     * @param revisedTotalPaise REQUEST_FIRST only: the vendor's revised total (null = listed price)
     * @param note              REQUEST_FIRST only: why the price changed / what's included, shown to the customer
     */
    @Transactional
    public EventBookingVendor accept(UUID vendorUserId, UUID bookingId, Long revisedTotalPaise, String note) {
        return accept(vendorUserId, bookingId, revisedTotalPaise, note, null);
    }

    /** @param workStartDate site-visit types only: when the work starts (becomes the booking date) */
    @Transactional
    public EventBookingVendor accept(UUID vendorUserId, UUID bookingId, Long revisedTotalPaise, String note,
                                     LocalDate workStartDate) {
        EventBookingVendor row = myPendingRow(vendorUserId, bookingId);
        EventBooking booking = eventRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        if (booking.getStatus() == EventBookingStatus.CANCELLED) {
            throw new IllegalStateException("The customer cancelled this booking");
        }
        if (booking.getStatus() == EventBookingStatus.INQUIRY) {
            return acceptRequest(row, booking, revisedTotalPaise, note, workStartDate);
        }
        if (workStartDate != null) {
            throw new IllegalStateException("The customer has already paid for this booking — the date can't be changed here");
        }
        if (revisedTotalPaise != null && revisedTotalPaise != booking.getTotalAmountPaise().longValue()) {
            throw new IllegalStateException("The customer has already paid for this booking — the price can't be changed now");
        }
        row.setStatus(VendorAssignmentStatus.CONFIRMED);
        row.setConfirmedAt(OffsetDateTime.now());
        row.setRespondBy(null);
        EventBookingVendor saved = assignmentRepo.save(row);
        log.info("Vendor user={} accepted storefront booking {}", vendorUserId, bookingId);
        eventBookingService.publish("event.booking.vendor.accepted", booking);
        return saved;
    }

    /**
     * REQUEST_FIRST: the vendor accepts the request, optionally at a revised price. The booking
     * moves to CONFIRMED, which is the state the customer can pay the advance from — that is the
     * "payment link" (my-bookings → Pay advance). Notifications go out on event.booking.quoted.
     */
    private EventBookingVendor acceptRequest(EventBookingVendor row, EventBooking booking,
                                             Long revisedTotalPaise, String note, LocalDate workStartDate) {
        long listed = booking.getTotalAmountPaise() == null ? 0 : booking.getTotalAmountPaise();
        long total = revisedTotalPaise == null ? listed : revisedTotalPaise;
        String cleanNote = trimOrNull(note);
        if (cleanNote != null && cleanNote.length() > 500) throw new IllegalArgumentException("Keep the note under 500 characters");

        ServiceListing listing = booking.getServiceListingId() == null ? null
                : listingRepo.findById(booking.getServiceListingId()).orElse(null);
        String serviceType = listing != null ? listing.getServiceType() : booking.getEventType();
        SiteVisitRules.checkQuote(serviceType, listed, total, cleanNote);
        if (workStartDate != null) {
            if (!SiteVisitRules.isSiteVisitType(serviceType)) {
                throw new IllegalArgumentException("A work start date is only for carpentry and interiors jobs");
            }
            SiteVisitRules.validateStartDate(workStartDate, LocalDate.now(IST));
            booking.setEventDate(workStartDate);
            booking.setMenuDescription(withMdField(booking.getMenuDescription(), "workStartDate", workStartDate.toString()));
        }
        // The rate the booking was made with; one without a price yet gets today's
        java.math.BigDecimal rate = CommissionRateService.agreedRate(booking);
        if (rate == null && listing != null) rate = commissionRateService.effectiveRate(listing);
        if (rate == null && listed > 0 && booking.getPlatformFeePaise() != null) {
            // Fall back to the rate the original quote used
            rate = java.math.BigDecimal.valueOf(booking.getPlatformFeePaise() * 100.0 / listed);
        }
        StorefrontPricing.Split s = StorefrontPricing.split(total, rate);

        booking.setTotalAmountPaise(s.totalPaise());
        booking.setOtherAddonsPaise(s.totalPaise());
        booking.setAdvanceAmountPaise(s.advancePaise() + DepositService.depositOf(booking));   // deposit doesn't change with the quote
        booking.setBalanceAmountPaise(s.balancePaise());
        booking.setPlatformFeePaise(s.platformFeePaise());
        booking.setChefEarningsPaise(s.vendorPayoutPaise());
        booking.setMenuDescription(withQuote(booking.getMenuDescription(), listed, total, cleanNote));
        // Venues: hold the date + session now, so nobody else takes it while the customer pays.
        String venueSession = VenueBookingService.sessionOf(booking.getMenuDescription());
        if (venueSession != null && booking.getServiceListingId() != null) {
            venueCalendar.hold(booking.getServiceListingId(), booking.getEventDate(), venueSession, booking.getId());
        }
        booking.setStatus(EventBookingStatus.CONFIRMED);
        booking.setQuotedAt(OffsetDateTime.now());
        booking.setConfirmedAt(OffsetDateTime.now());
        if (booking.getStartJobOtp() == null) booking.setStartJobOtp(String.format("%04d", RANDOM.nextInt(10000)));
        EventBooking saved = eventRepo.save(booking);

        row.setStatus(VendorAssignmentStatus.CONFIRMED);
        row.setConfirmedAt(OffsetDateTime.now());
        row.setRespondBy(null);
        row.setPayoutPaise(s.vendorPayoutPaise());
        EventBookingVendor savedRow = assignmentRepo.save(row);

        log.info("Vendor accepted storefront request {} ref={} listed={} quoted={}",
                saved.getId(), saved.getBookingRef(), listed, total);
        eventBookingService.publish("event.booking.quoted", saved);
        return savedRow;
    }

    /** Adds {"quote": {listedPaise, quotedPaise, note, at}} to the booking's menuDescription JSON. */
    @SuppressWarnings("unchecked")
    static String withQuote(String menuDescription, long listedPaise, long quotedPaise, String note) {
        Map<String, Object> md;
        try {
            md = menuDescription == null || menuDescription.isBlank()
                    ? new LinkedHashMap<>() : JSON.readValue(menuDescription, LinkedHashMap.class);
        } catch (Exception e) {
            md = new LinkedHashMap<>();
        }
        Map<String, Object> quote = new LinkedHashMap<>();
        quote.put("listedPaise", listedPaise);
        quote.put("quotedPaise", quotedPaise);
        if (note != null) quote.put("note", note);
        quote.put("at", OffsetDateTime.now().toString());
        md.put("quote", quote);
        Object b = md.get("breakdown");
        if (b instanceof Map<?, ?> || Boolean.TRUE.equals(md.get("quoteOnly"))) {
            long advance = Math.round(quotedPaise * (StorefrontPricing.ADVANCE_PCT / 100.0));
            md.put("breakdown", Map.of("total", quotedPaise, "advance", advance, "balance", quotedPaise - advance));
        }
        try {
            return JSON.writeValueAsString(md);
        } catch (Exception e) {
            throw new IllegalStateException("Could not save the quote", e);
        }
    }

    /** Sets one top-level key in the booking's menuDescription JSON, keeping everything else. */
    @SuppressWarnings("unchecked")
    static String withMdField(String menuDescription, String key, Object value) {
        Map<String, Object> md;
        try {
            md = menuDescription == null || menuDescription.isBlank()
                    ? new LinkedHashMap<>() : JSON.readValue(menuDescription, LinkedHashMap.class);
        } catch (Exception e) {
            md = new LinkedHashMap<>();
        }
        md.put(key, value);
        try {
            return JSON.writeValueAsString(md);
        } catch (Exception e) {
            throw new IllegalStateException("Could not save the booking details", e);
        }
    }

    // ── Vendor: schedule a site visit (CARPENTER / INTERIOR_DESIGNER) ──

    /**
     * The vendor answers a site-visit request by fixing a visit. The request stays INQUIRY (nothing
     * to pay yet); the vendor's deadline moves to the quote due date (visit + 3 days). Can be repeated
     * to reschedule until the quote is sent through {@link #accept}.
     */
    @Transactional
    public EventBooking scheduleVisit(UUID vendorUserId, UUID bookingId, LocalDate date, String time, String note) {
        EventBookingVendor row = myPendingRow(vendorUserId, bookingId);
        EventBooking booking = eventRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        if (booking.getStatus() != EventBookingStatus.INQUIRY) {
            throw new IllegalStateException("A visit can only be scheduled before you send the quote");
        }
        String serviceType = booking.getServiceListingId() == null ? booking.getEventType()
                : listingRepo.findById(booking.getServiceListingId()).map(ServiceListing::getServiceType)
                        .orElse(booking.getEventType());
        if (!SiteVisitRules.isSiteVisitType(serviceType)) {
            throw new IllegalArgumentException("Site visits are only for carpentry and interiors requests");
        }
        SiteVisitRules.validateVisit(date, time, LocalDate.now(IST));
        String cleanNote = trimOrNull(note);
        if (cleanNote != null && cleanNote.length() > SiteVisitRules.MAX_VISIT_NOTE_CHARS) {
            throw new IllegalArgumentException("Keep the note under " + SiteVisitRules.MAX_VISIT_NOTE_CHARS + " characters");
        }
        Map<String, Object> visit = new LinkedHashMap<>();
        visit.put("date", date.toString());
        visit.put("time", time.trim());
        if (cleanNote != null) visit.put("note", cleanNote);
        visit.put("scheduledAt", OffsetDateTime.now().toString());
        booking.setMenuDescription(withMdField(booking.getMenuDescription(), "siteVisit", visit));
        EventBooking saved = eventRepo.save(booking);

        row.setRespondBy(SiteVisitRules.quoteDueBy(date));
        assignmentRepo.save(row);

        log.info("Vendor user={} scheduled site visit for {} ref={} on {} {}", vendorUserId, bookingId,
                saved.getBookingRef(), date, time);
        eventBookingService.publish("event.booking.visit.scheduled", saved);
        return saved;
    }

    @Transactional
    public EventBookingVendor decline(UUID vendorUserId, UUID bookingId, String reason) {
        EventBookingVendor row = myPendingRow(vendorUserId, bookingId);
        return release(row, "Declined by vendor" + (isBlank(reason) ? "" : ": " + reason.trim()));
    }

    /** Assignments for the vendor's dashboard: which bookings still need accept / decline. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> myAssignments(UUID vendorUserId) {
        List<EventBookingVendor> rows = new ArrayList<>();
        for (PartnerVendor stub : partnerVendorRepo.findAllByUserId(vendorUserId)) {
            rows.addAll(assignmentRepo.findByVendorIdOrderByCreatedAtDesc(stub.getId()));
        }
        rows.sort(java.util.Comparator.comparing(EventBookingVendor::getCreatedAt,
                java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())));
        List<Map<String, Object>> out = new ArrayList<>();
        for (EventBookingVendor v : rows) {
            if (v.getStatus() == VendorAssignmentStatus.CANCELLED) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("bookingId", v.getEventBookingId());
            m.put("assignmentId", v.getId());
            m.put("status", v.getStatus().name());
            m.put("source", v.getSource());
            m.put("respondBy", v.getRespondBy());
            m.put("payoutPaise", v.getPayoutPaise());
            m.put("payoutStatus", v.getPayoutStatus());
            m.put("jobToken", v.getJobToken());   // the vendor's own job page
            out.add(m);
        }
        return out;
    }

    // ── Timeout: release unanswered storefront bookings to the platform pool ──

    @Scheduled(fixedDelayString = "${services.direct-booking.release-check-ms:600000}", initialDelay = 120000)
    @Transactional
    public void releaseExpired() {
        List<EventBookingVendor> expired = assignmentRepo.findByStatusAndSourceAndRespondByBefore(
                VendorAssignmentStatus.ASSIGNED, EventBookingVendor.SOURCE_STOREFRONT, OffsetDateTime.now());
        for (EventBookingVendor row : expired) {
            release(row, EventBookingService.NO_REPLY_REASON);
        }
        if (!expired.isEmpty()) log.info("Released {} unanswered storefront booking(s) to the platform pool", expired.size());
    }

    private EventBookingVendor release(EventBookingVendor row, String reason) {
        row.setStatus(VendorAssignmentStatus.CANCELLED);
        row.setCancelledAt(OffsetDateTime.now());
        row.setCancelReason(reason);
        row.setRespondBy(null);
        EventBookingVendor saved = assignmentRepo.save(row);
        eventRepo.findById(row.getEventBookingId()).ifPresent(b -> {
            if (b.getStatus() == EventBookingStatus.CANCELLED) return; // customer already cancelled
            if (b.getStatus() == EventBookingStatus.INQUIRY) {
                // Unpaid request the vendor turned down / let lapse: nothing to hand over — close it.
                b.setStatus(EventBookingStatus.CANCELLED);
                b.setCancelledAt(OffsetDateTime.now());
                b.setCancellationReason(reason);
                eventRepo.save(b);
                log.info("Storefront request {} closed: {}", b.getId(), reason);
                // Normally unpaid, but money paid on an open request must not stay with us.
                eventBookingService.refundPaymentsOnCancel(b, EventBookingStatus.INQUIRY,
                        CancellationRefundService.By.PARTNER_OR_PLATFORM);
                eventBookingService.publish("event.booking.cancelled", b);
                return;
            }
            log.info("Storefront booking {} released to platform pool: {}", b.getId(), reason);
            eventBookingService.publish("event.booking.vendor.released", b);
        });
        return saved;
    }

    private EventBookingVendor myPendingRow(UUID vendorUserId, UUID bookingId) {
        java.util.Set<UUID> stubIds = new java.util.HashSet<>();
        partnerVendorRepo.findAllByUserId(vendorUserId).forEach(s -> stubIds.add(s.getId()));
        if (stubIds.isEmpty()) throw new IllegalStateException("Only the booked vendor can respond to this booking");
        return assignmentRepo.findByEventBookingIdOrderByCreatedAtDesc(bookingId).stream()
                .filter(v -> stubIds.contains(v.getVendorId()))
                .filter(v -> v.getStatus() == VendorAssignmentStatus.ASSIGNED)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Nothing to respond to — this booking isn't waiting for you (already accepted, declined or released)"));
    }

    // ── helpers ─────────────────────────────────────────────

    private static int leadTimeHours(ServiceListing listing, Iterable<UUID> itemIds, Map<UUID, ServiceItem> items) {
        int h = listing.getDefaultLeadTimeHours() != null ? listing.getDefaultLeadTimeHours() : 0;
        for (UUID id : itemIds) {
            ServiceItem it = items.get(id);
            if (it != null && it.getLeadTimeHours() != null) h = Math.max(h, it.getLeadTimeHours());
        }
        return Math.max(0, h);
    }

    /** md.tent: what the tent is for, the site, and the day count / extra-day charge. */
    static Map<String, Object> tentDetails(List<String> functions, Map<String, Object> site,
                                           LocalDate setup, LocalDate removal, EventDetails.TentDays d) {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("functions", functions);
        t.put("site", site);
        t.put("setupDate", setup.toString());
        t.put("removalDate", removal.toString());
        t.put("days", d.days());
        t.put("includedDays", d.includedDays());
        if (d.extraDays() > 0) {
            t.put("extraDays", d.extraDays());
            t.put("extraDayPaise", d.extraDayPaise());
            t.put("extraPaise", d.extraPaise());
        }
        return t;
    }

    private static String menuDescription(String type, ServiceListing l, StorefrontPricing.Quote q,
                                          StorefrontPricing.Split amounts,
                                          LocalDate start, LocalDate end, ServiceCoverage.Result cov,
                                          boolean request, DepositService.Deposit deposit,
                                          Map<String, Object> extras) {
        Map<String, Object> md = new LinkedHashMap<>();
        md.put("type", type != null ? type : l.getServiceType());
        md.put("source", "STOREFRONT");
        md.put("bookingMode", request ? "REQUEST_FIRST" : "PAY_ADVANCE");
        md.put("listingId", l.getId().toString());
        md.put("vendorSlug", l.getVendorSlug());
        md.put("businessName", l.getBusinessName());
        md.put("startDate", start.toString());
        md.put("endDate", end.toString());
        md.put("units", q.units());
        md.put("coverage", cov.status().name());
        List<Map<String, Object>> lines = new ArrayList<>();
        for (StorefrontPricing.Line ln : q.lines()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("itemId", ln.itemId().toString());
            m.put("label", ln.title());
            m.put("qty", ln.qty());
            m.put("unitPaise", ln.unitPaise());
            m.put("units", ln.units());
            // SQFT / RFT: qty is the customer's estimated size; the vendor re-measures at the visit
            if (!"JOB".equals(ln.priceUnit())) m.put("priceUnit", ln.priceUnit());
            if (ln.addonPaise() > 0) m.put("addonPaise", ln.addonPaise());
            if (ln.choices() != null && !ln.choices().isEmpty()) m.put("choices", ln.choices());
            m.put("linePaise", ln.linePaise());
            lines.add(m);
        }
        boolean quoteOnly = extras != null && Boolean.TRUE.equals(extras.get("quoteOnly"));
        // No price on this line: the vendor sets it in the quote, which also adds the breakdown.
        if (quoteOnly) lines.add(new LinkedHashMap<>(Map.of("label", "Custom quote", "qty", 1)));
        md.put("items", lines);
        if (!quoteOnly) md.put("breakdown", Map.of("total", amounts.totalPaise(), "advance", amounts.advancePaise(), "balance", amounts.balancePaise()));
        if (extras != null) md.putAll(extras);
        if (deposit != null && deposit.totalPaise() > 0) {
            List<Map<String, Object>> dl = new ArrayList<>();
            for (DepositService.Line d : deposit.lines()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("itemId", d.itemId().toString());
                m.put("label", d.label());
                m.put("qty", d.qty());
                m.put("unitPaise", d.unitPaise());
                m.put("linePaise", d.linePaise());
                dl.add(m);
            }
            md.put("deposit", Map.of("totalPaise", deposit.totalPaise(), "lines", dl));
        }
        try {
            return JSON.writeValueAsString(md);
        } catch (Exception e) {
            throw new IllegalStateException("Could not serialise booking details", e);
        }
    }

    private static String generateRef() {
        StringBuilder sb = new StringBuilder("SF-");
        for (int i = 0; i < 8; i++) sb.append(REF_CHARS.charAt(RANDOM.nextInt(REF_CHARS.length())));
        return sb.toString();
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }

    private static String trimOrNull(String s) { return isBlank(s) ? null : s.trim(); }
}
