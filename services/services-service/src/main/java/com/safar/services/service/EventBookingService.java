package com.safar.services.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.dto.CreateEventBookingRequest;
import com.safar.services.dto.ModifyEventBookingRequest;
import com.safar.services.entity.ChefProfile;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.EventPricingDefault;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.ServiceListingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.ChefProfileRepository;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.EventPricingDefaultRepository;
import com.safar.services.repository.PartnerVendorRepository;
import com.safar.services.repository.ServiceListingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class EventBookingService {

    private final EventBookingRepository eventRepo;
    private final ChefProfileRepository chefProfileRepo;
    private final EventPricingDefaultRepository eventPricingRepo;
    private final KafkaTemplate<String, String> kafka;
    private final PartnerVendorRepository partnerVendorRepo;
    private final ServiceListingRepository serviceListingRepo;
    private final EventBookingVendorRepository eventBookingVendorRepo;
    private final PaymentClient paymentClient;
    private final VenueCalendar venueCalendar;
    private final ReviewMediaPolicy reviewMediaPolicy;
    private final FixedPriceService fixedPrices;
    private final CookVendorService cookVendors;
    /** Lazy: DepositService publishes through this service. */
    private final VendorCommission vendorCommission;
    private final org.springframework.beans.factory.ObjectProvider<DepositService> depositServiceProvider;
    /** Lazy: CancellationRefundService publishes through this service. */
    private final org.springframework.beans.factory.ObjectProvider<CancellationRefundService> cancellationRefundProvider;

    /** Hours a vendor has to accept a paid storefront booking before it is released to the pool. */
    @org.springframework.beans.factory.annotation.Value("${services.direct-booking.respond-hours:12}")
    private long directBookingRespondHours = 12;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHANUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Fixed-price service orders: the price comes from {@link ServicePriceList} / {@link DriverHirePricing}. */
    private static final String COOK_EVENT = "COOK_EVENT";

    /** The booking's price changes: keep the commission rate it was made with. */
    private long agreedCommission(EventBooking b, long newTotal) {
        String type = menuType(b.getMenuDescription());
        return fixedPrices.commissionAtAgreedRate(type != null ? type : COOK_EVENT, b.getTotalAmountPaise(), b.getPlatformFeePaise(), newTotal);
    }

    private record BespokeBreakdown(String type, long total, long advance) {}

    /** menuDescription.type, or null when absent / not JSON. */
    static String menuType(String menuDescription) {
        if (menuDescription == null || menuDescription.isBlank()) return null;
        try {
            Object t = JSON.readValue(menuDescription, new TypeReference<Map<String, Object>>() {}).get("type");
            return t instanceof String s ? s : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Sum the indicative estimates from servicesJson. Each entry looks like
     *   {"key":"photography","label":"Photographer","estPaise":1500000,...}
     * and we treat estPaise as the midpoint of the price range the frontend
     * showed the customer. Returns 0 if absent or unparseable — services
     * are optional and we never fail a booking over malformed estimates.
     */
    private long computeServicesEstimatePaise(String servicesJson) {
        if (servicesJson == null || servicesJson.isBlank()) return 0L;
        try {
            List<Map<String, Object>> list = JSON.readValue(
                servicesJson, new TypeReference<List<Map<String, Object>>>() {}
            );
            if (list == null) return 0L;
            long total = 0L;
            for (Map<String, Object> svc : list) {
                Object est = svc.get("estPaise");
                if (est instanceof Number) total += ((Number) est).longValue();
            }
            return total;
        } catch (Exception e) {
            log.warn("Failed to parse servicesJson for estimate: {}", e.getMessage());
            return 0L;
        }
    }

    /**
     * Compute staff cost from a JSON map of role → count, e.g.
     *   {"waiter": 2, "cleaner": 1, "bartender": 1}
     * Rates are looked up from STAFF_ROLE rows in event_pricing_defaults so
     * they remain configurable. Returns 0 on any parse/lookup failure rather
     * than failing the booking.
     */
    private long computeStaffPaiseFromRoles(String staffRolesJson) {
        if (staffRolesJson == null || staffRolesJson.isBlank()) return 0L;
        try {
            Map<String, Integer> roleCounts = JSON.readValue(
                staffRolesJson, new TypeReference<Map<String, Integer>>() {}
            );
            if (roleCounts == null || roleCounts.isEmpty()) return 0L;
            List<EventPricingDefault> roles = eventPricingRepo
                .findByCategoryAndActiveTrueOrderBySortOrderAsc("STAFF_ROLE");
            long total = 0L;
            for (EventPricingDefault role : roles) {
                Integer count = roleCounts.get(role.getItemKey());
                if (count != null && count > 0) {
                    total += (long) count * role.getDefaultPricePaise();
                }
            }
            return total;
        } catch (Exception e) {
            log.warn("Failed to parse staffRolesJson='{}': {}", staffRolesJson, e.getMessage());
            return 0L;
        }
    }

    @Transactional(readOnly = true)
    public Page<EventBooking> browseEvents(Pageable pageable) {
        return eventRepo.findAll(pageable);
    }

    private static final long DECORATION_DEFAULT_PAISE = 500000L;  // ₹5,000
    private static final long CAKE_DEFAULT_PAISE = 200000L;        // ₹2,000
    private static final long STAFF_PER_PERSON_PAISE = 150000L;    // ₹1,500

    private String generateEventRef() {
        StringBuilder sb = new StringBuilder("SE-");
        for (int i = 0; i < 8; i++) {
            sb.append(ALPHANUMERIC.charAt(RANDOM.nextInt(ALPHANUMERIC.length())));
        }
        return sb.toString();
    }

    @Transactional
    public EventBooking createEventBooking(UUID customerId, CreateEventBookingRequest req) {
        ChefProfile chef = null;
        if (req.chefId() != null) {
            chef = chefProfileRepo.findById(req.chefId()).orElse(null);
        }

        int guestCount = req.guestCount() != null ? req.guestCount() : 50;

        // Fixed-price services (singer / decor / pandit / cake / appliance / staff / driver) are
        // priced here from what was picked, never from the total the browser sent.
        String menuDescription = req.menuDescription();
        if (VenueBookingService.MENU_TYPE.equals(menuType(menuDescription))) {
            // Venues are priced from the venue's own rate card and hold its calendar.
            throw new IllegalArgumentException("Book venues from the venue's page");
        }
        BespokeBreakdown bespoke;
        Integer durationHours = req.durationHours();
        String staffRolesJson = req.staffRolesJson();
        long depositPaise = 0;
        if ("DRIVER_HIRE".equals(menuType(menuDescription))) {
            DriverHirePricing.Priced priced = DriverHirePricing.price(menuDescription, req.eventTime());
            menuDescription = priced.menuDescription();
            bespoke = new BespokeBreakdown("DRIVER_HIRE", priced.breakdown().total(), priced.breakdown().advance());
        } else if (ServicePriceList.handles(menuType(menuDescription))) {
            ServicePriceList.Priced priced = ServicePriceList.price(menuDescription, req.eventDate(), fixedPrices.overrides());
            menuDescription = priced.menuDescription();
            if (priced.hours() != null) durationHours = priced.hours();   // staff: what was paid for
            if (priced.staffRolesJson() != null) staffRolesJson = priced.staffRolesJson();
            bespoke = new BespokeBreakdown(priced.type(), priced.total(), priced.advance());
            depositPaise = priced.deposit();
        } else {
            bespoke = null;
        }

        // Calculate food cost: use chef's eventMinPlatePaise or default ₹300/plate.
        // Bespoke service bookings have no chef / food component — zero it out.
        long pricePerPlate = chef != null && chef.getEventMinPlatePaise() != null
                ? chef.getEventMinPlatePaise() : 30000L;
        long totalFoodPaise = bespoke != null ? 0L : pricePerPlate * guestCount;

        // Add-ons
        long decorationPaise = Boolean.TRUE.equals(req.decorationRequired()) ? DECORATION_DEFAULT_PAISE : 0L;
        long cakePaise = Boolean.TRUE.equals(req.cakeRequired()) ? CAKE_DEFAULT_PAISE : 0L;
        long staffPaise = computeStaffPaiseFromRoles(req.staffRolesJson());
        if (staffPaise == 0L) {
            int staffCount = Boolean.TRUE.equals(req.staffRequired()) && req.staffCount() != null ? req.staffCount() : 0;
            staffPaise = staffCount * STAFF_PER_PERSON_PAISE;
        }

        // Indicative partner-service estimate. Stored in otherAddonsPaise so the
        // existing bookkeeping lines (totalAmountPaise, platformFeePaise, etc.)
        // pick it up automatically. Chef will reconcile with the real vendor
        // quote before the customer pays the balance.
        long servicesEstPaise = computeServicesEstimatePaise(req.servicesJson());

        long totalAmountPaise, advanceAmountPaise, balanceAmountPaise;
        if (bespoke != null) {
            totalAmountPaise   = bespoke.total;
            advanceAmountPaise = bespoke.advance > 0 ? bespoke.advance : totalAmountPaise * 60 / 100;
            balanceAmountPaise = totalAmountPaise - advanceAmountPaise;
            // Route the money into the line-item field that best matches the
            // type so the admin expandable row shows it in a sensible place.
            decorationPaise = 0L;
            cakePaise       = 0L;
            staffPaise      = 0L;
            servicesEstPaise = 0L;
            switch (bespoke.type) {
                case "EVENT_DECOR":      decorationPaise  = bespoke.total; break;
                case "DESIGNER_CAKE":    cakePaise        = bespoke.total; break;
                case "STAFF_HIRE":       staffPaise       = bespoke.total; break;
                case "LIVE_MUSIC":
                case "PANDIT_PUJA":
                case "APPLIANCE_RENTAL":
                default:                 servicesEstPaise = bespoke.total; break;
            }
        } else {
            totalAmountPaise   = totalFoodPaise + decorationPaise + cakePaise + staffPaise + servicesEstPaise;
            advanceAmountPaise = totalAmountPaise * 50 / 100;
            balanceAmountPaise = totalAmountPaise - advanceAmountPaise;
        }
        long platformFeePaise = fixedPrices.commission(bespoke != null ? bespoke.type : COOK_EVENT, totalAmountPaise);
        long chefEarningsPaise = totalAmountPaise - platformFeePaise;

        EventBooking event = EventBooking.builder()
                .bookingRef(generateEventRef())
                .chefId(chef != null ? chef.getId() : null)
                .customerId(customerId)
                .chefName(chef != null ? chef.getName() : null)
                .customerName(req.customerName())
                .customerPhone(req.customerPhone())
                .customerEmail(req.customerEmail())
                .eventType(req.eventType())
                .eventDate(req.eventDate())
                .eventTime(req.eventTime())
                .durationHours(durationHours != null ? durationHours : 4)
                .guestCount(guestCount)
                .venueAddress(req.venueAddress())
                .city(req.city())
                .locality(req.locality())
                .pincode(req.pincode())
                .menuPackageId(req.menuPackageId())
                .menuDescription(menuDescription)
                .cuisinePreferences(req.cuisinePreferences())
                .pricePerPlatePaise(pricePerPlate)
                .totalFoodPaise(totalFoodPaise)
                .decorationPaise(decorationPaise)
                .cakePaise(cakePaise)
                .staffPaise(staffPaise)
                .otherAddonsPaise(servicesEstPaise)
                .totalAmountPaise(totalAmountPaise)
                .advanceAmountPaise(advanceAmountPaise + depositPaise)   // a refundable deposit rides with the advance
                .depositPaise(depositPaise > 0 ? depositPaise : null)
                .depositStatus(depositPaise > 0 ? DepositService.UNPAID : null)
                .balanceAmountPaise(balanceAmountPaise)
                .platformFeePaise(platformFeePaise)
                .chefEarningsPaise(chefEarningsPaise)
                .specialRequests(req.specialRequests())
                .servicesJson(req.servicesJson())
                .staffRolesJson(staffRolesJson)
                .panditCount(req.panditCount() != null && req.panditCount() > 0 ? req.panditCount() : 1)
                .samagriTier(req.samagriTier())
                // Bespoke service bookings (singer / decor / cake / pandit /
                // staff / appliance) ship with a fixed catalog price — there's
                // no chef quote step. Skip INQUIRY → QUOTED → CONFIRMED and
                // mark them CONFIRMED on creation so the customer can pay the
                // advance immediately. Traditional cook events still start
                // at INQUIRY and wait for the chef to quote.
                .status(bespoke != null ? EventBookingStatus.CONFIRMED : EventBookingStatus.INQUIRY)
                .confirmedAt(bespoke != null ? OffsetDateTime.now() : null)
                .startJobOtp(bespoke != null ? String.format("%04d", new java.security.SecureRandom().nextInt(10000)) : null)
                .build();

        EventBooking saved = eventRepo.save(event);
        log.info("Event booking created: {} ref={} chef={} customer={} status={}", saved.getId(), saved.getBookingRef(), chef != null ? chef.getId() : "unassigned", customerId, saved.getStatus());

        try {
            kafka.send("event.booking.created", saved.getId().toString(), buildEventJson(saved));
        } catch (Exception e) {
            log.warn("Failed to send event.booking.created Kafka event: {}", e.getMessage());
        }

        return saved;
    }

    @Transactional
    public EventBooking quoteEvent(UUID chefId, UUID eventId, Long totalAmountPaise) {
        EventBooking event = eventRepo.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));

        ChefProfile chef = chefProfileRepo.findByUserId(chefId)
                .orElseThrow(() -> new IllegalArgumentException("Chef profile not found"));
        chef.ensureNotSuspended();

        if (event.getChefId() != null && !event.getChefId().equals(chef.getId())) {
            throw new IllegalArgumentException("Not authorized to quote this event");
        }
        // If no chef assigned yet (inquiry), assign this chef
        if (event.getChefId() == null) {
            event.setChefId(chef.getId());
            event.setChefName(chef.getName());
        }
        if (event.getStatus() != EventBookingStatus.INQUIRY) {
            throw new IllegalArgumentException("Event must be in INQUIRY status to quote");
        }

        // Recalculate fees based on chef's quoted total
        long platformFeePaise = agreedCommission(event, totalAmountPaise);
        long chefEarningsPaise = totalAmountPaise - platformFeePaise;
        long advanceAmountPaise = totalAmountPaise * 50 / 100;
        long balanceAmountPaise = totalAmountPaise - advanceAmountPaise;

        long payoutBefore = VendorPayout.defaultFor(event);
        event.setTotalAmountPaise(totalAmountPaise);
        event.setPlatformFeePaise(platformFeePaise);
        event.setChefEarningsPaise(chefEarningsPaise);
        event.setAdvanceAmountPaise(advanceAmountPaise);
        event.setBalanceAmountPaise(balanceAmountPaise);
        event.setStatus(EventBookingStatus.QUOTED);
        event.setQuotedAt(OffsetDateTime.now());

        EventBooking saved = eventRepo.save(event);
        VendorPayout.priceChanged(eventBookingVendorRepo, saved, payoutBefore, false);
        log.info("Event booking quoted: {} totalPaise={}", eventId, totalAmountPaise);

        try {
            kafka.send("event.booking.quoted", saved.getId().toString(), buildEventJson(saved));
        } catch (Exception e) {
            log.warn("Failed to send event.booking.quoted Kafka event: {}", e.getMessage());
        }

        return saved;
    }

    @Transactional
    public EventBooking confirmEvent(UUID customerId, UUID eventId) {
        EventBooking event = eventRepo.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));

        if (!event.getCustomerId().equals(customerId)) {
            throw new IllegalArgumentException("Not authorized to confirm this event");
        }
        if (event.getStatus() != EventBookingStatus.QUOTED) {
            throw new IllegalArgumentException("Event must be in QUOTED status to confirm");
        }

        event.setStatus(EventBookingStatus.CONFIRMED);
        event.setConfirmedAt(OffsetDateTime.now());
        if (event.getStartJobOtp() == null) {
            event.setStartJobOtp(String.format("%04d", new java.security.SecureRandom().nextInt(10000)));
        }
        EventBooking saved = eventRepo.save(event);
        log.info("Event booking confirmed: {}", eventId);

        try {
            kafka.send("event.booking.confirmed", saved.getId().toString(), buildEventJson(saved));
        } catch (Exception e) {
            log.warn("Failed to send event.booking.confirmed Kafka event: {}", e.getMessage());
        }

        return saved;
    }

    @Transactional
    public EventBooking markAdvancePaid(UUID customerId, UUID eventId,
                                        String razorpayOrderId, String razorpayPaymentId) {
        EventBooking event = eventRepo.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));

        if (!event.getCustomerId().equals(customerId)) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "You can only pay advance for your own event bookings");
        }
        // Already recorded with this payment (e.g. the webhook reconciler got there first).
        if (razorpayPaymentId != null && razorpayPaymentId.trim().equals(event.getAdvanceRazorpayPaymentId())) {
            return event;
        }
        return recordAdvancePayment(event, razorpayOrderId, razorpayPaymentId);
    }

    /**
     * Records a verified advance payment. Used by the customer's checkout callback and by
     * the webhook reconciler (customer closed the browser after paying).
     */
    @Transactional
    public EventBooking recordAdvancePayment(EventBooking event, String razorpayOrderId, String razorpayPaymentId) {
        UUID eventId = event.getId();
        if (event.getStatus() != EventBookingStatus.CONFIRMED) {
            throw new IllegalArgumentException("Event must be CONFIRMED before marking advance paid");
        }

        // Razorpay handles are mandatory — without them we'd be flipping the booking
        // to ADVANCE_PAID (and emailing "Payment Received") on the caller's say-so.
        // Both are issued by Razorpay's checkout success callback, so a legit caller
        // always has them; a direct-API / admin-impersonation caller skipping payment
        // will not. Mirrors payBalance().
        if (razorpayOrderId == null || razorpayOrderId.isBlank()
                || razorpayPaymentId == null || razorpayPaymentId.isBlank()) {
            throw new IllegalArgumentException(
                    "razorpayOrderId and razorpayPaymentId are required to record advance payment");
        }
        // The ids alone prove nothing (anyone can type them). payment-service checks with
        // Razorpay that this is a captured payment for this booking's order covering the
        // advance, and records the payment id for refunds.
        paymentClient.confirmEventPayment(eventId, razorpayOrderId.trim(), razorpayPaymentId.trim(),
                event.getAdvanceAmountPaise() == null ? 0 : event.getAdvanceAmountPaise());
        event.setAdvanceRazorpayOrderId(razorpayOrderId);
        event.setAdvanceRazorpayPaymentId(razorpayPaymentId);
        log.info("Event booking {} advance paid online: razorpayPaymentId={}", eventId, razorpayPaymentId);
        return advanceReceived(event);
    }

    /** The advance is in (online or cash): books the job, starts the vendor's clock and tells everyone. */
    private EventBooking advanceReceived(EventBooking event) {
        UUID eventId = event.getId();
        event.setStatus(EventBookingStatus.ADVANCE_PAID);
        // Backstop: if a CONFIRMED booking somehow lacks the start-job OTP (legacy
        // rows, manual admin confirms, or a creation race), mint one here so the
        // customer always has something to share with the partner on the day.
        if (event.getStartJobOtp() == null || event.getStartJobOtp().isBlank()) {
            event.setStartJobOtp(String.format("%04d", new java.security.SecureRandom().nextInt(10000)));
        }
        DepositService deposits = depositService();
        if (deposits != null) deposits.onAdvancePaid(event);   // appliance deposit now held by the platform
        EventBooking saved = eventRepo.save(event);

        // Direct storefront booking: the vendor's response clock starts once the
        // customer has actually paid (unpaid carts shouldn't page the vendor).
        OffsetDateTime respondBy = OffsetDateTime.now().plusHours(directBookingRespondHours);
        for (EventBookingVendor v : eventBookingVendorRepo.findByEventBookingIdAndStatusAndSource(
                eventId, VendorAssignmentStatus.ASSIGNED, EventBookingVendor.SOURCE_STOREFRONT)) {
            v.setRespondBy(respondBy);
            eventBookingVendorRepo.save(v);
        }
        cookVendors.advancePaid(saved);

        try {
            kafka.send("event.booking.advance.paid", saved.getId().toString(), buildEventJson(saved));
        } catch (Exception e) {
            log.warn("Failed to send event.booking.advance.paid Kafka event: {}", e.getMessage());
        }

        return saved;
    }

    @Transactional
    public EventBooking startJob(UUID chefId, UUID eventId, String otp) {
        EventBooking event = eventRepo.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));

        ChefProfile chef = chefProfileRepo.findByUserId(chefId)
                .orElseThrow(() -> new IllegalArgumentException("Chef profile not found"));
        chef.ensureNotSuspended();

        if (event.getChefId() == null || !event.getChefId().equals(chef.getId())) {
            throw new IllegalArgumentException("Not authorized to start this event");
        }
        // Allow CONFIRMED/ADVANCE_PAID → IN_PROGRESS, and also let an IN_PROGRESS event
        // whose jobStartedAt is null (legacy / stuck rows) be recovered via the OTP path.
        boolean recoverableInProgress = event.getStatus() == EventBookingStatus.IN_PROGRESS
                && event.getJobStartedAt() == null;
        if (event.getStatus() != EventBookingStatus.CONFIRMED
                && event.getStatus() != EventBookingStatus.ADVANCE_PAID
                && !recoverableInProgress) {
            throw new IllegalArgumentException("Event must be CONFIRMED or ADVANCE_PAID to start");
        }
        if (event.getStartJobOtp() == null || !event.getStartJobOtp().equals(otp)) {
            throw new IllegalArgumentException("Invalid OTP");
        }

        event.setStatus(EventBookingStatus.IN_PROGRESS);
        event.setJobStartedAt(OffsetDateTime.now());
        EventBooking saved = eventRepo.save(event);
        log.info("Event booking job started: {}", eventId);
        return saved;
    }

    @Transactional
    public EventBooking payBalance(UUID customerId, UUID eventId,
                                    String razorpayOrderId, String razorpayPaymentId) {
        EventBooking event = eventRepo.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));

        if (!event.getCustomerId().equals(customerId)) {
            throw new org.springframework.security.access.AccessDeniedException("Not authorized to pay this event");
        }
        if (razorpayPaymentId != null && razorpayPaymentId.trim().equals(event.getBalanceRazorpayPaymentId())) {
            return event;   // already recorded with this payment
        }
        return recordBalancePayment(event, razorpayOrderId, razorpayPaymentId);
    }

    /**
     * Admin: the customer paid in cash. {@code all} = everything still due, otherwise only the advance.
     * Never replaces an online payment, and nothing here can be refunded automatically.
     */
    @Transactional
    public EventBooking recordCashPayment(UUID adminId, UUID eventId, boolean all, String note) {
        EventBooking event = eventRepo.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));
        CashPayment.Due due = CashPayment.due(event, all);
        CashPayment.ensureNoUnrecordedOnlinePayment(paymentClient, eventId,
                event.getAdvanceRazorpayPaymentId(), event.getBalanceRazorpayPaymentId());

        OffsetDateTime now = OffsetDateTime.now();
        if (due.advance()) event.setAdvanceCashAt(now);
        if (due.balance()) {
            event.setBalanceCashAt(now);
            event.setBalancePaidAt(now);
        }
        event.setCashRecordedBy(adminId);
        if (CashPayment.note(note) != null) event.setCashNote(CashPayment.note(note));
        log.info("Cash recorded for {} by admin {}: advance={} balance={}", event.getBookingRef(), adminId, due.advance(), due.balance());
        return due.advance() && event.getStatus() == EventBookingStatus.CONFIRMED ? advanceReceived(event) : eventRepo.save(event);
    }

    /** Records a verified balance payment (checkout callback or webhook reconciler). */
    @Transactional
    public EventBooking recordBalancePayment(EventBooking event, String razorpayOrderId, String razorpayPaymentId) {
        UUID eventId = event.getId();
        if (event.getBalancePaidAt() != null) {
            throw new IllegalArgumentException("Balance already paid");
        }
        if (event.getStatus() == EventBookingStatus.CANCELLED) {
            throw new IllegalArgumentException("Cannot pay a cancelled event");
        }
        // The advance comes first: nothing is payable until the vendor accepts, and then
        // only the advance. Without this a customer could pay the balance on an open request.
        boolean advanceDue = event.getAdvanceAmountPaise() != null && event.getAdvanceAmountPaise() > 0;
        if (event.getStatus() == EventBookingStatus.INQUIRY || event.getStatus() == EventBookingStatus.QUOTED
                || (event.getStatus() == EventBookingStatus.CONFIRMED && advanceDue)) {
            throw new IllegalArgumentException("The advance must be paid before the balance");
        }
        // Razorpay handles are mandatory — without them we'd be flipping
        // balance_paid_at on the customer's say-so. Both are issued by
        // Razorpay's checkout success callback, so a legit caller always
        // has them; a direct-API caller skipping payment will not.
        if (razorpayOrderId == null || razorpayOrderId.isBlank()
                || razorpayPaymentId == null || razorpayPaymentId.isBlank()) {
            throw new IllegalArgumentException(
                    "razorpayOrderId and razorpayPaymentId are required to record balance payment");
        }
        // Verified with Razorpay by payment-service (see markAdvancePaid).
        paymentClient.confirmEventPayment(eventId, razorpayOrderId.trim(), razorpayPaymentId.trim(),
                event.getBalanceAmountPaise() == null ? 0 : event.getBalanceAmountPaise());

        event.setBalanceRazorpayOrderId(razorpayOrderId);
        event.setBalanceRazorpayPaymentId(razorpayPaymentId);
        event.setBalancePaidAt(OffsetDateTime.now());
        EventBooking saved = eventRepo.save(event);
        log.info("Event booking balance paid: {} razorpayPaymentId={}", eventId, razorpayPaymentId);
        return saved;
    }

    @Transactional
    public EventBooking completeEvent(UUID chefId, UUID eventId) {
        EventBooking event = eventRepo.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));

        ChefProfile chef = chefProfileRepo.findByUserId(chefId)
                .orElseThrow(() -> new IllegalArgumentException("Chef profile not found"));
        chef.ensureNotSuspended();

        if (event.getChefId() == null || !event.getChefId().equals(chef.getId())) {
            throw new IllegalArgumentException("Not authorized to complete this event");
        }
        if (event.getStatus() != EventBookingStatus.ADVANCE_PAID && event.getStatus() != EventBookingStatus.IN_PROGRESS) {
            throw new IllegalArgumentException("Event must be ADVANCE_PAID or IN_PROGRESS to complete");
        }

        event.setStatus(EventBookingStatus.COMPLETED);
        event.setCompletedAt(OffsetDateTime.now());

        // Update chef total bookings
        chef.setTotalBookings(chef.getTotalBookings() + 1);
        chefProfileRepo.save(chef);

        EventBooking saved = eventRepo.save(event);
        log.info("Event booking completed: {}", eventId);

        try {
            kafka.send("event.booking.completed", saved.getId().toString(), buildEventJson(saved));
        } catch (Exception e) {
            log.warn("Failed to send event.booking.completed Kafka event: {}", e.getMessage());
        }

        return saved;
    }

    /** Closes a job that is done. Empty when it was already closed or cancelled. The caller tells the customer. */
    @Transactional
    public java.util.Optional<EventBooking> finish(UUID eventId) {
        if (eventRepo.finish(eventId, OffsetDateTime.now()) == 0) return java.util.Optional.empty();
        EventBooking event = eventRepo.findById(eventId).orElseThrow();
        if (event.getChefId() != null) {   // same count as completeEvent
            chefProfileRepo.findById(event.getChefId()).ifPresent(c -> c.setTotalBookings((c.getTotalBookings() == null ? 0 : c.getTotalBookings()) + 1));
        }
        return java.util.Optional.of(event);
    }

    @Transactional
    public EventBooking cancelEvent(UUID userId, UUID eventId, String reason) {
        EventBooking event = eventRepo.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));

        ChefProfile chefProfile = chefProfileRepo.findByUserId(userId).orElse(null);
        boolean isChef = chefProfile != null && event.getChefId() != null && event.getChefId().equals(chefProfile.getId());
        boolean isCustomer = event.getCustomerId().equals(userId);

        if (!isChef && !isCustomer) {
            throw new IllegalArgumentException("Not authorized to cancel this event");
        }
        if (isChef) {
            chefProfile.ensureNotSuspended();
        }
        if (event.getStatus() == EventBookingStatus.CANCELLED || event.getStatus() == EventBookingStatus.COMPLETED) {
            throw new IllegalArgumentException("Event cannot be cancelled in current status");
        }

        EventBookingStatus before = event.getStatus();
        event.setStatus(EventBookingStatus.CANCELLED);
        event.setCancellationReason(reason);
        event.setCancelledAt(OffsetDateTime.now());
        EventBooking saved = eventRepo.save(event);
        log.info("Event booking cancelled: {} by userId={}", eventId, userId);
        releaseCalendarHold(saved);
        refundDepositOnCancel(saved);
        refundPaymentsOnCancel(saved, before, isCustomer
                ? CancellationRefundService.By.CUSTOMER : CancellationRefundService.By.PARTNER_OR_PLATFORM);
        withdrawRatingOnCancel(saved);

        try {
            kafka.send("event.booking.cancelled", saved.getId().toString(), buildEventJson(saved));
        } catch (Exception e) {
            log.warn("Failed to send event.booking.cancelled Kafka event: {}", e.getMessage());
        }

        return saved;
    }

    @Transactional
    public EventBooking rateEvent(UUID customerId, UUID eventId, int rating, String comment) {
        return rateEvent(customerId, eventId, rating, comment, null, null, null, null);
    }

    /** Overall stars + optional comment, aspect stars (quality / punctuality / value for money), photos and videos. */
    @Transactional
    public EventBooking rateEvent(UUID customerId, UUID eventId, int rating, String comment,
                                  Integer quality, Integer punctuality, Integer value,
                                  com.safar.services.dto.ReviewMediaRequest media) {
        for (Integer a : new Integer[]{quality, punctuality, value}) {
            if (a != null && (a < 1 || a > 5)) throw new IllegalArgumentException("Each star rating must be between 1 and 5");
        }
        if (comment != null && comment.length() > 2000) {
            throw new IllegalArgumentException("Please keep the review under 2000 characters");
        }
        EventBooking event = eventRepo.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));

        if (!event.getCustomerId().equals(customerId)) {
            throw new IllegalArgumentException("Not authorized to rate this event");
        }
        // Rating unlocks in two cases:
        //   1. Partner has marked the job COMPLETED (the canonical path)
        //   2. Status is ADVANCE_PAID/IN_PROGRESS AND the event date is in the
        //      past — partners frequently forget to mark complete, and we want
        //      the customer to be able to leave a review the day after the
        //      event without chasing the partner.
        // Pre-event states (INQUIRY/QUOTED/CONFIRMED/PENDING*) and CANCELLED
        // are still rejected.
        boolean isCompleted = event.getStatus() == EventBookingStatus.COMPLETED;
        boolean eventHappened =
                (event.getStatus() == EventBookingStatus.ADVANCE_PAID
                        || event.getStatus() == EventBookingStatus.IN_PROGRESS)
                && event.getEventDate() != null
                && event.getEventDate().isBefore(java.time.LocalDate.now().plusDays(1)); // today or earlier
        if (!isCompleted && !eventHappened) {
            throw new IllegalArgumentException("Rating unlocks after the event has been delivered");
        }
        if (event.getRatingGiven() != null) {
            throw new IllegalArgumentException("Event already rated");
        }
        if (rating < 1 || rating > 5) {
            throw new IllegalArgumentException("Rating must be between 1 and 5");
        }

        event.setRatingGiven(rating);
        event.setReviewComment(comment == null || comment.isBlank() ? null : comment.trim());
        if (media != null) {
            event.setReviewPhotoUrls(reviewMediaPolicy.photos(customerId, media.photoUrls()));
            event.setReviewVideoUrls(reviewMediaPolicy.videos(customerId, media.videoUrls()));
        }
        event.setRatingQuality(quality);
        event.setRatingPunctuality(punctuality);
        event.setRatingValue(value);
        event.setReviewedAt(java.time.OffsetDateTime.now());

        applyRatingToAggregates(event, rating, true);

        log.info("Event booking rated: {} rating={} chef={} hasVendor={}",
                eventId, rating, event.getChefId(),
                event.getChefId() == null);
        return eventRepo.save(event);
    }

    /**
     * Adds (rate) or removes (cancelled after rating) one rating from the running
     * averages of the chef profile, the assigned PartnerVendor and its ServiceListing.
     * Lookups that fail are skipped so a missing/legacy row never blocks the caller.
     */
    private void applyRatingToAggregates(EventBooking event, int rating, boolean add) {
        if (event.getChefId() != null) {
            chefProfileRepo.findById(event.getChefId()).ifPresent(chef -> {
                RatingAggregates.Avg r = RatingAggregates.apply(
                        java.math.BigDecimal.valueOf(chef.getRating()), chef.getReviewCount(), rating, add, 1);
                chef.setRating(r.avg() == null ? 0.0 : r.avg().doubleValue());
                chef.setReviewCount(r.count());
                chefProfileRepo.save(chef);
            });
        }
        // Self-service vendor bookings (pandit / cake / decor / singer / staff /
        // appliance / venue) have chef_id = NULL and route through EventBookingVendor.
        eventBookingVendorRepo.findFirstByEventBookingIdAndStatusNot(event.getId(), VendorAssignmentStatus.CANCELLED)
                .ifPresent(assignment -> partnerVendorRepo.findById(assignment.getVendorId()).ifPresent(vendor -> {
                    RatingAggregates.Avg v = RatingAggregates.apply(vendor.getRatingAvg(), vendor.getRatingCount(), rating, add, 2);
                    vendor.setRatingAvg(v.avg() == null ? java.math.BigDecimal.ZERO : v.avg());
                    vendor.setRatingCount(v.count());
                    partnerVendorRepo.save(vendor);
                    if (vendor.getServiceListingId() != null) {
                        serviceListingRepo.findById(vendor.getServiceListingId()).ifPresent(listing -> {
                            RatingAggregates.Avg l = RatingAggregates.apply(listing.getAvgRating(), listing.getRatingCount(), rating, add, 2);
                            listing.setAvgRating(l.avg());
                            listing.setRatingCount(l.count());
                            serviceListingRepo.save(listing);
                        });
                    }
                }));
    }

    /** A rated booking that gets cancelled must stop counting toward the averages. */
    private void withdrawRatingOnCancel(EventBooking event) {
        if (event.getRatingGiven() == null) return;
        try {
            applyRatingToAggregates(event, event.getRatingGiven(), false);
            log.info("Withdrew rating {} of cancelled event {} from averages", event.getRatingGiven(), event.getId());
        } catch (Exception e) {
            log.warn("Could not withdraw rating of cancelled event {}: {}", event.getId(), e.getMessage());
        }
    }

    @Transactional
    public EventBooking modifyEventBooking(UUID customerId, UUID eventId, ModifyEventBookingRequest req) {
        EventBooking event = eventRepo.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));

        if (!event.getCustomerId().equals(customerId)) {
            throw new IllegalArgumentException("Not authorized to modify this event");
        }
        if (event.getServiceListingId() != null) {
            // Storefront bookings are priced from the vendor's items (and the vendor's quote) —
            // cancel and rebook to change them.
            throw new IllegalArgumentException("Storefront bookings can't be modified — cancel and book again");
        }
        if (event.getStatus() != EventBookingStatus.INQUIRY && event.getStatus() != EventBookingStatus.QUOTED) {
            throw new IllegalArgumentException("Event can only be modified in INQUIRY or QUOTED status");
        }

        long payoutBefore = VendorPayout.defaultFor(event);
        // Apply non-null fields
        if (req.eventDate() != null) event.setEventDate(req.eventDate());
        if (req.eventTime() != null) event.setEventTime(req.eventTime());
        if (req.durationHours() != null) event.setDurationHours(req.durationHours());
        if (req.venueAddress() != null) event.setVenueAddress(req.venueAddress());
        if (req.city() != null) event.setCity(req.city());
        if (req.locality() != null) event.setLocality(req.locality());
        if (req.pincode() != null) event.setPincode(req.pincode());
        if (req.menuDescription() != null) event.setMenuDescription(req.menuDescription());
        if (req.cuisinePreferences() != null) event.setCuisinePreferences(req.cuisinePreferences());
        if (req.specialRequests() != null) event.setSpecialRequests(req.specialRequests());
        if (req.servicesJson() != null) event.setServicesJson(req.servicesJson());

        // If guest count or add-ons changed, recalculate pricing
        boolean recalculate = false;
        if (req.guestCount() != null) { event.setGuestCount(req.guestCount()); recalculate = true; }
        if (req.decorationRequired() != null) {
            event.setDecorationPaise(Boolean.TRUE.equals(req.decorationRequired()) ? DECORATION_DEFAULT_PAISE : 0L);
            recalculate = true;
        }
        if (req.cakeRequired() != null) {
            event.setCakePaise(Boolean.TRUE.equals(req.cakeRequired()) ? CAKE_DEFAULT_PAISE : 0L);
            recalculate = true;
        }
        if (req.staffRolesJson() != null) {
            event.setStaffRolesJson(req.staffRolesJson());
            long staffPaise = computeStaffPaiseFromRoles(req.staffRolesJson());
            if (staffPaise == 0L && (req.staffRequired() != null || req.staffCount() != null)) {
                int staffCount = Boolean.TRUE.equals(req.staffRequired()) && req.staffCount() != null ? req.staffCount() : 0;
                staffPaise = staffCount * STAFF_PER_PERSON_PAISE;
            }
            event.setStaffPaise(staffPaise);
            recalculate = true;
        } else if (req.staffRequired() != null || req.staffCount() != null) {
            int staffCount = Boolean.TRUE.equals(req.staffRequired()) && req.staffCount() != null ? req.staffCount() : 0;
            event.setStaffPaise(staffCount * STAFF_PER_PERSON_PAISE);
            recalculate = true;
        }

        if (recalculate) {
            long totalFoodPaise = event.getPricePerPlatePaise() * event.getGuestCount();
            event.setTotalFoodPaise(totalFoodPaise);

            long totalAmountPaise = totalFoodPaise + event.getDecorationPaise() + event.getCakePaise()
                    + event.getStaffPaise() + event.getOtherAddonsPaise();
            long advanceAmountPaise = totalAmountPaise * 50 / 100;
            long balanceAmountPaise = totalAmountPaise - advanceAmountPaise;
            long platformFeePaise = agreedCommission(event, totalAmountPaise);
            long chefEarningsPaise = totalAmountPaise - platformFeePaise;

            event.setTotalAmountPaise(totalAmountPaise);
            event.setAdvanceAmountPaise(advanceAmountPaise);
            event.setBalanceAmountPaise(balanceAmountPaise);
            event.setPlatformFeePaise(platformFeePaise);
            event.setChefEarningsPaise(chefEarningsPaise);
        }

        // If was QUOTED and customer modifies, reset to INQUIRY so chef re-quotes
        if (event.getStatus() == EventBookingStatus.QUOTED) {
            event.setStatus(EventBookingStatus.INQUIRY);
            event.setQuotedAt(null);
        }

        event.setModifiedAt(OffsetDateTime.now());
        event.setModificationCount(event.getModificationCount() != null ? event.getModificationCount() + 1 : 1);

        EventBooking saved = eventRepo.save(event);
        VendorPayout.priceChanged(eventBookingVendorRepo, saved, payoutBefore, false);
        log.info("Event booking modified: {} by customer={}", eventId, customerId);
        return saved;
    }

    @Transactional
    public EventBooking adminCancelEvent(UUID eventId, String reason) {
        EventBooking event = eventRepo.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));
        if (event.getStatus() == EventBookingStatus.CANCELLED || event.getStatus() == EventBookingStatus.COMPLETED) {
            throw new IllegalArgumentException("Event cannot be cancelled in current status");
        }
        EventBookingStatus before = event.getStatus();
        event.setStatus(EventBookingStatus.CANCELLED);
        event.setCancellationReason(reason != null ? reason : "Cancelled by admin");
        event.setCancelledAt(OffsetDateTime.now());
        EventBooking saved = eventRepo.save(event);
        log.info("Admin cancelled event booking: {}", eventId);
        releaseCalendarHold(saved);
        refundDepositOnCancel(saved);
        refundPaymentsOnCancel(saved, before, CancellationRefundService.By.PARTNER_OR_PLATFORM);
        withdrawRatingOnCancel(saved);
        try { kafka.send("event.booking.cancelled", saved.getId().toString(), buildEventJson(saved)); }
        catch (Exception e) { log.warn("Kafka event.booking.cancelled failed: {}", e.getMessage()); }
        return saved;
    }

    /**
     * Closes a booking whose service time has passed while it still waited on the vendor
     * (INQUIRY / QUOTED) or on the customer's advance (CONFIRMED). Re-checked here, so a
     * booking paid or cancelled in the meantime is left alone (returns null). Open vendor
     * assignments are cancelled too, so it leaves the vendor's to-do list.
     *
     * @param notify false for old backlog rows, so customers aren't messaged about long-past dates
     */
    @Transactional
    public EventBooking expireUnpaid(UUID eventId, String reason, boolean notify) {
        EventBooking event = eventRepo.findById(eventId).orElse(null);
        if (event == null) return null;
        EventBookingStatus st = event.getStatus();
        if (st != EventBookingStatus.INQUIRY && st != EventBookingStatus.QUOTED && st != EventBookingStatus.CONFIRMED) return null;
        if (event.getAdvanceRazorpayPaymentId() != null) return null;

        EventBookingStatus before = event.getStatus();
        event.setStatus(EventBookingStatus.CANCELLED);
        event.setCancellationReason(reason);
        event.setCancelledAt(OffsetDateTime.now());
        EventBooking saved = eventRepo.save(event);
        for (EventBookingVendor v : eventBookingVendorRepo.findByEventBookingIdOrderByCreatedAtDesc(eventId)) {
            if (v.getStatus() == VendorAssignmentStatus.ASSIGNED || v.getStatus() == VendorAssignmentStatus.CONFIRMED) {
                v.setStatus(VendorAssignmentStatus.CANCELLED);
                v.setCancelledAt(OffsetDateTime.now());
                v.setCancelReason(reason);
                v.setRespondBy(null);
                eventBookingVendorRepo.save(v);
            }
        }
        releaseCalendarHold(saved);
        refundDepositOnCancel(saved);
        refundPaymentsOnCancel(saved, before, CancellationRefundService.By.PARTNER_OR_PLATFORM);
        withdrawRatingOnCancel(saved);
        log.info("Event booking {} expired ({}): {}", saved.getBookingRef(), st, reason);
        if (notify) {
            try { kafka.send("event.booking.cancelled", saved.getId().toString(), buildEventJson(saved)); }
            catch (Exception e) { log.warn("Kafka event.booking.cancelled failed: {}", e.getMessage()); }
        }
        return saved;
    }

    @Transactional
    public EventBooking adminCompleteEvent(UUID eventId) {
        EventBooking event = eventRepo.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));
        if (event.getStatus() == EventBookingStatus.COMPLETED || event.getStatus() == EventBookingStatus.CANCELLED) {
            throw new IllegalArgumentException("Event cannot be completed in current status");
        }
        event.setStatus(EventBookingStatus.COMPLETED);
        event.setCompletedAt(OffsetDateTime.now());
        EventBooking saved = eventRepo.save(event);
        log.info("Admin completed event booking: {}", eventId);
        try { kafka.send("event.booking.completed", saved.getId().toString(), buildEventJson(saved)); }
        catch (Exception e) { log.warn("Kafka event.booking.completed failed: {}", e.getMessage()); }
        return saved;
    }

    @Transactional
    public EventBooking adminAssignChef(UUID eventId, UUID chefId) {
        EventBooking event = eventRepo.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));
        ChefProfile chef = chefProfileRepo.findById(chefId)
                .orElseThrow(() -> new IllegalArgumentException("Chef not found"));

        long payoutBefore = VendorPayout.defaultFor(event);
        event.setChefId(chef.getId());
        event.setChefName(chef.getName());

        // Recalculate with chef's plate price if available. Never after a payment: the customer agreed to that price.
        boolean paid = event.getAdvanceRazorpayPaymentId() != null || event.getAdvanceCashAt() != null;
        if (chef.getEventMinPlatePaise() != null && !paid) {
            event.setPricePerPlatePaise(chef.getEventMinPlatePaise());
            long totalFoodPaise = chef.getEventMinPlatePaise() * event.getGuestCount();
            event.setTotalFoodPaise(totalFoodPaise);
            long totalAmountPaise = totalFoodPaise + event.getDecorationPaise() + event.getCakePaise()
                    + event.getStaffPaise() + event.getOtherAddonsPaise();
            long platformFeePaise = agreedCommission(event, totalAmountPaise);
            event.setTotalAmountPaise(totalAmountPaise);
            event.setAdvanceAmountPaise(totalAmountPaise * 50 / 100);
            event.setBalanceAmountPaise(totalAmountPaise - event.getAdvanceAmountPaise());
            event.setPlatformFeePaise(platformFeePaise);
            event.setChefEarningsPaise(totalAmountPaise - event.getPlatformFeePaise());
        }

        log.info("Admin assigned chef {} to event {}", chefId, eventId);
        EventBooking saved = eventRepo.save(event);
        VendorPayout.priceChanged(eventBookingVendorRepo, saved, payoutBefore, false);
        cookVendors.assignedByTeam(saved, chef);
        return saved;
    }

    @Transactional(readOnly = true)
    public List<EventBooking> getMyEvents(UUID customerId) {
        return eventRepo.findByCustomerId(customerId);
    }

    @Transactional(readOnly = true)
    public List<EventBooking> getChefEvents(UUID chefId) {
        ChefProfile chef = chefProfileRepo.findByUserId(chefId)
                .orElseThrow(() -> new IllegalArgumentException("Chef profile not found"));
        return eventRepo.findByChefId(chef.getId());
    }

    @Transactional(readOnly = true)
    public EventBooking getEvent(UUID eventId) {
        return eventRepo.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));
    }

    // ── V28: vendor-side queries (self-service ServiceListing vendors) ──────

    /** All bookings currently assigned to this vendor (via PartnerVendor stub). */
    @Transactional(readOnly = true)
    public List<EventBooking> getMyVendorBookings(UUID vendorUserId) {
        return eventRepo.findAssignedToVendorUser(vendorUserId);
    }

    /**
     * Open inquiries this vendor could fulfill. Derives the vendor's eligible
     * service-types + cities from their VERIFIED ServiceListings, then asks the
     * repo for unassigned bookings matching either filter.
     */
    @Transactional(readOnly = true)
    public List<EventBooking> getOpenInquiriesForVendor(UUID vendorUserId) {
        List<ServiceListing> myListings = serviceListingRepo.findByVendorUserId(vendorUserId).stream()
                .filter(l -> l.getStatus() == ServiceListingStatus.VERIFIED)
                .toList();
        if (myListings.isEmpty()) return List.of();

        // Collect distinct menuDescription.type strings the vendor can serve
        java.util.Set<String> typesSet = new java.util.HashSet<>();
        java.util.Set<String> citiesSet = new java.util.HashSet<>();
        boolean serveEverywhere = false;
        for (ServiceListing l : myListings) {
            String mappedType = mapListingTypeToMenuType(l.getServiceType());
            if (mappedType != null) typesSet.add(mappedType);
            // The home town always counts, also when the vendor lists only other towns
            boolean hasCities = l.getCities() != null && !l.getCities().isEmpty();
            boolean hasHome = l.getHomeCity() != null && !l.getHomeCity().isBlank();
            if (hasCities) {
                for (String c : l.getCities()) citiesSet.addAll(List.of(ServiceCoverage.cityNames(c)));
            }
            if (hasHome) citiesSet.addAll(List.of(ServiceCoverage.cityNames(l.getHomeCity())));
            if (!hasCities && !hasHome) {
                // No city info → treat as serve-everywhere for this listing
                serveEverywhere = true;
            }
        }
        if (typesSet.isEmpty()) return List.of();

        String[] types  = typesSet.toArray(new String[0]);
        String[] cities = serveEverywhere ? new String[0] : citiesSet.toArray(new String[0]);
        return eventRepo.findOpenInquiries(types, cities);
    }

    /**
     * Self-service vendor marks the booking complete after job is done.
     * Mirrors {@link #completeEvent} but authorizes via PartnerVendor.
     */
    @Transactional
    public EventBooking completeAsVendor(UUID vendorUserId, UUID bookingId) {
        EventBooking event = eventRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));
        java.util.Set<UUID> stubIds = myStubIds(vendorUserId);
        if (stubIds.isEmpty()) throw new IllegalStateException("No vendor profile found");

        boolean assigned = eventBookingVendorRepo.findByEventBookingIdOrderByCreatedAtDesc(bookingId).stream()
                .anyMatch(v -> stubIds.contains(v.getVendorId())
                        && v.getStatus() != VendorAssignmentStatus.CANCELLED);
        if (!assigned) throw new IllegalStateException("You are not assigned to this booking");

        if (event.getStatus() != EventBookingStatus.ADVANCE_PAID
                && event.getStatus() != EventBookingStatus.IN_PROGRESS) {
            throw new IllegalArgumentException("Event must be ADVANCE_PAID or IN_PROGRESS to complete");
        }
        if (DriverBookingService.needsSettlement(event.getMenuDescription())) {
            throw new IllegalArgumentException("Enter the odometer readings and final bill before completing this trip");
        }

        event.setStatus(EventBookingStatus.COMPLETED);
        event.setCompletedAt(OffsetDateTime.now());
        if (event.getChefId() != null) {   // same count as completeEvent
            chefProfileRepo.findById(event.getChefId()).ifPresent(c -> c.setTotalBookings((c.getTotalBookings() == null ? 0 : c.getTotalBookings()) + 1));
        }
        EventBooking saved = eventRepo.save(event);
        log.info("Event booking {} completed by vendor user={}", bookingId, vendorUserId);
        return saved;
    }

    /**
     * Self-service vendor (pandit/decor/cake/singer/staff) starts the job by
     * entering the OTP customer shared with them. Mirrors {@link #startJob}
     * but authorizes via PartnerVendor + event_booking_vendor rather than
     * ChefProfile (vendors don't have chef profiles).
     */
    @Transactional
    public EventBooking startJobAsVendor(UUID vendorUserId, UUID bookingId, String otp) {
        EventBooking event = eventRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Event booking not found"));
        java.util.Set<UUID> stubIds = myStubIds(vendorUserId);
        if (stubIds.isEmpty()) throw new IllegalStateException("No vendor profile found");

        boolean assigned = eventBookingVendorRepo.findByEventBookingIdOrderByCreatedAtDesc(bookingId).stream()
                .anyMatch(v -> stubIds.contains(v.getVendorId())
                        && v.getStatus() != VendorAssignmentStatus.CANCELLED);
        if (!assigned) throw new IllegalStateException("You are not assigned to this booking");

        boolean recoverableInProgress = event.getStatus() == EventBookingStatus.IN_PROGRESS
                && event.getJobStartedAt() == null;
        if (event.getStatus() != EventBookingStatus.CONFIRMED
                && event.getStatus() != EventBookingStatus.ADVANCE_PAID
                && !recoverableInProgress) {
            throw new IllegalArgumentException("Event must be CONFIRMED or ADVANCE_PAID to start");
        }
        if (event.getStartJobOtp() == null || !event.getStartJobOtp().equals(otp)) {
            throw new IllegalArgumentException("Invalid OTP");
        }

        event.setStatus(EventBookingStatus.IN_PROGRESS);
        event.setJobStartedAt(OffsetDateTime.now());
        EventBooking saved = eventRepo.save(event);
        log.info("Event booking {} started by vendor user={}", bookingId, vendorUserId);
        return saved;
    }

    /**
     * Vendor pushes their current geolocation + ETA to a booking they're
     * assigned to. Authorization: caller must own a PartnerVendor row that is
     * actively assigned to this booking. Customer's tracking panel polls these
     * fields — works the same way it does for cook bookings.
     */
    @Transactional
    public EventBooking updateVendorLocation(UUID vendorUserId, UUID bookingId,
                                              Double lat, Double lng, Integer etaMinutes) {
        EventBooking booking = eventRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found: " + bookingId));
        java.util.Set<UUID> stubIds = myStubIds(vendorUserId);
        if (stubIds.isEmpty()) throw new IllegalStateException("No vendor profile found for current user");

        boolean assigned = eventBookingVendorRepo.findByEventBookingIdOrderByCreatedAtDesc(bookingId).stream()
                .anyMatch(v -> stubIds.contains(v.getVendorId())
                        && v.getStatus() != VendorAssignmentStatus.CANCELLED);
        if (!assigned) {
            throw new IllegalStateException("You are not assigned to this booking");
        }

        booking.setChefLat(lat);
        booking.setChefLng(lng);
        booking.setEtaMinutes(etaMinutes);
        booking.setLocationUpdatedAt(OffsetDateTime.now());
        return eventRepo.save(booking);
    }

    /**
     * Self-claim an open inquiry. Idempotent — if the vendor already has a row
     * on this booking, returns it. Refuses if a different vendor has already
     * claimed (active row exists) or if the booking has a chef assigned.
     */
    @Transactional
    public EventBookingVendor claimBooking(UUID vendorUserId, UUID bookingId) {
        EventBooking booking = eventRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found: " + bookingId));
        if (booking.getChefId() != null) {
            throw new IllegalStateException("Booking already has a chef assigned");
        }
        List<PartnerVendor> stubs = partnerVendorRepo.findAllByUserId(vendorUserId);
        if (stubs.isEmpty()) {
            throw new IllegalStateException("No vendor profile found — your service listing must be approved first");
        }
        java.util.Set<UUID> stubIds = new java.util.HashSet<>();
        stubs.forEach(s -> stubIds.add(s.getId()));

        // Already claimed by someone (including possibly self)?
        for (EventBookingVendor existing : eventBookingVendorRepo.findByEventBookingIdOrderByCreatedAtDesc(bookingId)) {
            if (existing.getStatus() != VendorAssignmentStatus.CANCELLED) {
                if (stubIds.contains(existing.getVendorId())) return existing;
                throw new IllegalStateException("Booking already claimed by another vendor");
            }
        }

        String closed = claimClosedReason(booking, java.time.ZonedDateTime.now(java.time.ZoneId.of("Asia/Kolkata")));
        if (closed != null) throw new IllegalStateException(closed);

        PartnerVendor stub = stubForBooking(stubs, booking);
        vendorCommission.given(booking, stub);
        EventBookingVendor row = EventBookingVendor.builder()
                .eventBookingId(bookingId)
                .vendorId(stub.getId())
                .status(VendorAssignmentStatus.ASSIGNED)
                .assignedAt(OffsetDateTime.now())
                .payoutPaise(VendorPayout.defaultFor(booking))
                .adminNotes("Self-claimed by vendor")
                .source(EventBookingVendor.SOURCE_CLAIM)
                .build();
        EventBookingVendor saved = eventBookingVendorRepo.save(row);
        log.info("Vendor user={} stub={} self-claimed booking={}", vendorUserId, stub.getId(), bookingId);
        return saved;
    }

    /** Why a vendor can't take this booking any more, or null when it is still open. */
    static String claimClosedReason(EventBooking b, java.time.ZonedDateTime now) {
        if (b.getStatus() == EventBookingStatus.CANCELLED || b.getStatus() == EventBookingStatus.COMPLETED) {
            return "This booking is already closed";
        }
        if (b.getEventDate() != null
                && !now.isBefore(b.getEventDate().atTime(BookingTime.parse(b.getEventTime())).atZone(java.time.ZoneId.of("Asia/Kolkata")))) {
            return "The date of this booking has passed";
        }
        return null;
    }

    /** Publish a booking lifecycle event (best-effort — never fails the caller). */
    public void publish(String topic, EventBooking e) {
        try {
            kafka.send(topic, e.getId().toString(), buildEventJson(e));
        } catch (Exception ex) {
            log.warn("Failed to send {} Kafka event: {}", topic, ex.getMessage());
        }
    }

    private DepositService depositService() {
        return depositServiceProvider == null ? null : depositServiceProvider.getIfAvailable();
    }

    /** A cancelled appliance rental gives back a paid deposit in full (no-op for everything else). */
    void refundDepositOnCancel(EventBooking e) {
        DepositService deposits = depositService();
        if (deposits != null) deposits.onCancelled(e);
    }

    /** Gives back what the customer paid, by the cancellation rules (nothing to do for an unpaid booking). */
    void refundPaymentsOnCancel(EventBooking e, EventBookingStatus before, CancellationRefundService.By by) {
        CancellationRefundService refunds = cancellationRefundProvider == null ? null : cancellationRefundProvider.getIfAvailable();
        if (refunds != null) refunds.onCancelled(e, before, by);
        long cash = CashPayment.paidPaise(e);
        if (cash <= 0) return;
        try {   // cash can't go back through Razorpay: a person has to settle it
            kafka.send("event.booking.reminder", e.getId().toString(), CashPayment.cancelledMessage(
                    e.getId(), e.getBookingRef(), cash, by == CancellationRefundService.By.CUSTOMER));
        } catch (Exception ex) {
            log.error("Booking {} was cancelled after a cash payment; the team was not told: {}", e.getBookingRef(), ex.getMessage());
        }
    }

    /** Tells the customer how much was refunded (the amount replaces any deposit amount on the event). */
    void publishRefunded(EventBooking e, long amountPaise) {
        try {
            var node = (com.fasterxml.jackson.databind.node.ObjectNode) EVENT_JSON.readTree(buildEventJson(e));
            node.put("refundAmountPaise", amountPaise);
            kafka.send("event.booking.refunded", e.getId().toString(), EVENT_JSON.writeValueAsString(node));
        } catch (Exception ex) {
            log.warn("Failed to send event.booking.refunded for {}: {}", e.getId(), ex.getMessage());
        }
    }

    /** A cancelled venue booking frees its date + session (no-op for everything else). */
    void releaseCalendarHold(EventBooking e) {
        if (venueCalendar != null && e.getServiceListingId() != null) venueCalendar.release(e.getId());
    }

    /** Inverse of ServiceListingService.mapToVendorType — listing type → menuDescription.type. */
    static String mapListingTypeToMenuType(String serviceListingType) {
        if (serviceListingType == null) return null;
        return switch (serviceListingType) {
            case "CAKE_DESIGNER" -> "DESIGNER_CAKE";
            case "PANDIT"        -> "PANDIT_PUJA";
            case "DECORATOR"     -> "EVENT_DECOR";
            case "SINGER"        -> "LIVE_MUSIC";
            case "STAFF_HIRE"    -> "STAFF_HIRE";
            case "APPLIANCE_RENTAL" -> "APPLIANCE_RENTAL";
            case "DRIVER_HIRE"   -> "DRIVER_HIRE";
            case "VENUE"         -> "VENUE";
            case "TENT_HOUSE"    -> "TENT_HOUSE";
            case "MEHENDI"       -> "MEHENDI";
            case "MAKEUP_ARTIST" -> "MAKEUP_ARTIST";
            case "INTERIOR_DESIGNER" -> "INTERIOR_DESIGNER";
            case "CARPENTER"     -> "CARPENTER";
            default              -> null;
        };
    }

    /** Shown to the customer, and tells notification-service why the request closed. */
    public static final String NO_REPLY_REASON = "The vendor didn't confirm in time";

    /** Unpaid request that closed because the vendor never answered. */
    static boolean closedWithoutReply(EventBooking e) {
        return e.getStatus() == EventBookingStatus.CANCELLED && e.getAdvanceRazorpayPaymentId() == null
                && NO_REPLY_REASON.equals(e.getCancellationReason());
    }

    private String buildEventJson(EventBooking e) {
        String base = buildBaseEventJson(e);
        Map<String, Object> sf = storefrontEventFields(e);
        if (sf.isEmpty()) return base;
        try {
            String extra = EVENT_JSON.writeValueAsString(sf);
            // splice {"a":1} + {"b":2} -> {"a":1,"b":2}
            return base.substring(0, base.length() - 1) + "," + extra.substring(1);
        } catch (Exception ex) {
            log.warn("Could not add storefront fields to event {}: {}", e.getId(), ex.getMessage());
            return base;
        }
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper EVENT_JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    /**
     * Direct storefront bookings have no chefId — the vendor is the listing owner.
     * Adds source, vendorUserId / vendorName, the accept-by deadline and a short
     * item summary so notification-service can tell the vendor (in-app, email, SMS).
     */
    private Map<String, Object> storefrontEventFields(EventBooking e) {
        if (e.getServiceListingId() == null) return Map.of();
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("source", "STOREFRONT");
        serviceListingRepo.findById(e.getServiceListingId()).ifPresent(l -> {
            if (l.getVendorUserId() != null) m.put("vendorUserId", l.getVendorUserId().toString());
            if (l.getBusinessName() != null) m.put("vendorName", l.getBusinessName());
        });
        eventBookingVendorRepo.findByEventBookingIdAndStatusAndSource(
                        e.getId(), VendorAssignmentStatus.ASSIGNED, EventBookingVendor.SOURCE_STOREFRONT)
                .stream().map(EventBookingVendor::getRespondBy).filter(java.util.Objects::nonNull).findFirst()
                .ifPresent(t -> m.put("respondBy", t.atZoneSameInstant(java.time.ZoneId.of("Asia/Kolkata"))
                        .format(java.time.format.DateTimeFormatter.ofPattern("d MMM, h:mm a"))));
        if (closedWithoutReply(e)) m.put("cancelCause", "VENDOR_NO_REPLY");
        String items = storefrontItemsSummary(e.getMenuDescription());
        if (!items.isEmpty()) m.put("itemsSummary", items);
        m.putAll(storefrontQuoteFields(e.getMenuDescription()));
        m.putAll(driverSettlementFields(e.getMenuDescription()));
        m.putAll(DepositService.eventFields(e));
        return m;
    }

    /** Driver trips closed with the odometer: km, refund due and the refund's amount (for notifications). */
    static Map<String, Object> driverSettlementFields(String menuDescription) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        if (menuDescription == null || !menuDescription.contains("settlement")) return m;
        try {
            var st = EVENT_JSON.readTree(menuDescription).path("settlement");
            if (!st.isObject()) return m;
            m.put("settledKm", st.path("km").asLong(0));
            m.put("refundDuePaise", st.path("refundDuePaise").asLong(0));
            var r = st.path("refund");
            if (r.isObject()) {
                m.put("refundStatus", r.path("status").asText(""));
                m.put("refundAmountPaise", r.path("amountPaise").asLong(0));
            }
        } catch (Exception ignored) { /* not JSON */ }
        return m;
    }

    /** bookingMode (PAY_ADVANCE | REQUEST_FIRST) + the vendor's revised quote, if any. */
    static Map<String, Object> storefrontQuoteFields(String menuDescription) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("bookingMode", "PAY_ADVANCE");
        if (menuDescription == null || menuDescription.isBlank()) return m;
        try {
            var md = EVENT_JSON.readTree(menuDescription);
            if ("REQUEST_FIRST".equals(md.path("bookingMode").asText())) m.put("bookingMode", "REQUEST_FIRST");
            var q = md.path("quote");
            if (q.isObject()) {
                long listed = q.path("listedPaise").asLong(0);
                long quoted = q.path("quotedPaise").asLong(0);
                m.put("quoteChanged", listed > 0 && listed != quoted);   // no listed price = a first quote, not a change
                m.put("listedTotalPaise", listed);
                if (q.hasNonNull("note")) m.put("quoteNote", q.get("note").asText());
            }
            // Carpentry / interiors: the vendor's site visit and the agreed work start date
            var v = md.path("siteVisit");
            if (v.isObject()) {
                m.put("siteVisitDate", v.path("date").asText(""));
                m.put("siteVisitTime", v.path("time").asText(""));
                if (v.hasNonNull("note")) m.put("siteVisitNote", v.get("note").asText());
            }
            if (md.hasNonNull("workStartDate")) m.put("workStartDate", md.get("workStartDate").asText());
        } catch (Exception ignored) { /* not JSON — leave defaults */ }
        return m;
    }

    /** "Wedding sangeet ×1 (Sufi, with sound, arrive 18:30)" — from menuDescription.items. */
    static String storefrontItemsSummary(String menuDescription) {
        if (menuDescription == null || menuDescription.isBlank()) return "";
        try {
            var root = EVENT_JSON.readTree(menuDescription);
            var items = root.path("items");
            if (!items.isArray()) {
                // Driver partner trips carry a one-line summary instead of items
                String summary = root.path("summary").asText("");
                return summary.length() > 300 ? summary.substring(0, 297) + "..." : summary;
            }
            List<String> parts = new ArrayList<>();
            for (var it : items) {
                StringBuilder sb = new StringBuilder(it.path("label").asText("Item"))
                        .append(" ×").append(it.path("qty").asInt(1));
                var c = it.path("choices");
                List<String> ch = new ArrayList<>();
                if (c.hasNonNull("genre")) ch.add(c.get("genre").asText());
                if (c.hasNonNull("sound")) {
                    String s = c.get("sound").asText();
                    ch.add("WITHOUT".equals(s) ? "no sound equipment" : "with sound");
                }
                if (c.hasNonNull("arrivalTime")) ch.add("arrive " + c.get("arrivalTime").asText());
                if (!ch.isEmpty()) sb.append(" (").append(String.join(", ", ch)).append(")");
                parts.add(sb.toString());
            }
            String joined = String.join("; ", parts);
            return joined.length() > 300 ? joined.substring(0, 297) + "..." : joined;
        } catch (Exception ex) {
            return "";
        }
    }

    private String buildBaseEventJson(EventBooking e) {
        return String.format(
                "{\"bookingId\":\"%s\",\"bookingRef\":\"%s\",\"chefId\":\"%s\",\"customerId\":\"%s\","
                + "\"chefName\":\"%s\",\"customerName\":\"%s\",\"eventType\":\"%s\",\"eventDate\":\"%s\","
                + "\"eventTime\":\"%s\",\"guestCount\":%d,\"venueAddress\":\"%s\",\"city\":\"%s\","
                + "\"totalAmountPaise\":%d,\"advanceAmountPaise\":%d,\"balanceAmountPaise\":%d,"
                + "\"durationHours\":%d,\"status\":\"%s\",\"serviceCategory\":\"%s\","
                + "\"customerEmail\":\"%s\",\"customerPhone\":\"%s\"}",
                e.getId(),
                e.getBookingRef() != null ? e.getBookingRef() : "",
                e.getChefId() != null ? e.getChefId() : "",
                e.getCustomerId() != null ? e.getCustomerId() : "",
                e.getChefName() != null ? e.getChefName() : "",
                e.getCustomerName() != null ? e.getCustomerName() : "",
                e.getEventType() != null ? e.getEventType() : "",
                e.getEventDate() != null ? e.getEventDate() : "",
                e.getEventTime() != null ? e.getEventTime() : "",
                e.getGuestCount() != null ? e.getGuestCount() : 0,
                e.getVenueAddress() != null ? e.getVenueAddress().replace("\"", "\\\"") : "",
                e.getCity() != null ? e.getCity() : "",
                e.getTotalAmountPaise() != null ? e.getTotalAmountPaise() : 0,
                e.getAdvanceAmountPaise() != null ? e.getAdvanceAmountPaise() : 0,
                e.getBalanceAmountPaise() != null ? e.getBalanceAmountPaise() : 0,
                e.getDurationHours() != null ? e.getDurationHours() : 0,
                e.getStatus() != null ? e.getStatus() : "",
                extractServiceCategory(e.getMenuDescription()),
                e.getCustomerEmail() != null ? e.getCustomerEmail() : "",
                e.getCustomerPhone() != null ? e.getCustomerPhone() : "");
    }

    /** IDs of every PartnerVendor row (one per ServiceListing) owned by this user. */
    private java.util.Set<UUID> myStubIds(UUID vendorUserId) {
        java.util.Set<UUID> ids = new java.util.HashSet<>();
        partnerVendorRepo.findAllByUserId(vendorUserId).forEach(s -> ids.add(s.getId()));
        return ids;
    }

    /**
     * A user with several listings has several stubs; claim with the one whose
     * listing serves this booking's vertical (menuDescription.type). Falls back
     * to the first stub when nothing matches.
     */
    private PartnerVendor stubForBooking(List<PartnerVendor> stubs, EventBooking booking) {
        if (stubs.size() == 1) return stubs.get(0);
        String type = extractServiceCategory(booking.getMenuDescription());
        if (!type.isEmpty()) {
            for (PartnerVendor s : stubs) {
                if (s.getServiceListingId() == null) continue;
                String listingType = serviceListingRepo.findById(s.getServiceListingId())
                        .map(ServiceListing::getServiceType).orElse(null);
                if (type.equals(mapListingTypeToMenuType(listingType))) return s;
            }
        }
        return stubs.get(0);
    }

    /**
     * Pulls the `type` discriminator out of menuDescription JSON so notifications
     * can render copy specific to the service vertical (PANDIT_PUJA, CAKE_DESIGNER,
     * EVENT_DECOR, LIVE_MUSIC, STAFF_HIRE, APPLIANCE_RENTAL, COOK, …). Defaults to
     * empty string when the field is missing or the JSON is unparseable — the
     * consumer treats that as a generic "event" booking.
     */
    private String extractServiceCategory(String menuDescription) {
        if (menuDescription == null || menuDescription.isBlank()) return "";
        try {
            Map<String, Object> md = JSON.readValue(menuDescription, new TypeReference<Map<String, Object>>() {});
            Object t = md.get("type");
            return t == null ? "" : t.toString();
        } catch (Exception ex) {
            return "";
        }
    }
}
