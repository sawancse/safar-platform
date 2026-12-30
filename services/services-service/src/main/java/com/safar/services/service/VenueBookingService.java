package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.dto.VenueBookingRequest;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.VenueAttributes;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.ServiceListingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.PartnerVendorRepository;
import com.safar.services.repository.ServiceListingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Wedding / event venue bookings, priced per plate from the venue's rate card.
 *
 * Flow (reuses the storefront request flow):
 *   1. book()  – customer picks a date, session, guest count and menu package; the server
 *                prices it (VenueRateCard) and sends the venue a request (INQUIRY).
 *   2. the venue accepts, keeping or revising the quote (StorefrontBookingService.accept);
 *      the session is then held on the venue's calendar (VenueCalendar.hold) → CONFIRMED,
 *      and the customer pays the advance.
 *   3. a hold whose advance isn't paid within the hold window is cancelled and the date
 *      released (expireUnpaidHolds); any cancellation releases the date too.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class VenueBookingService {

    public static final String MENU_TYPE = "VENUE";
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String REF_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    static final Set<String> OCCASIONS = Set.of("WEDDING", "RECEPTION", "ENGAGEMENT", "SANGEET", "MEHENDI", "HALDI",
            "BIRTHDAY", "ANNIVERSARY", "CORPORATE", "OTHER");
    /** Indicative start time and length per session, for the booking's eventTime / durationHours. */
    private static final Map<String, String> SESSION_START = Map.of("LUNCH", "12:00", "DINNER", "19:00", "FULL_DAY", "10:00");
    private static final Map<String, Integer> SESSION_HOURS = Map.of("LUNCH", 5, "DINNER", 5, "FULL_DAY", 14);

    @Value("${services.venue.respond-hours:24}")
    private long respondHours = 24;

    @Value("${services.venue.hold-hours:72}")
    private long holdHours = 72;

    private final ServiceListingRepository listingRepo;
    private final PartnerVendorRepository partnerVendorRepo;
    private final EventBookingRepository eventRepo;
    private final EventBookingVendorRepository assignmentRepo;
    private final CommissionRateService commissionRateService;
    private final EventBookingService eventBookingService;
    private final VenueCalendar calendar;

    // ── Public: calendar ────────────────────────────────────

    @Transactional(readOnly = true)
    public List<Map<String, Object>> calendar(UUID listingId, LocalDate from, LocalDate to) {
        ServiceListing listing = listingRepo.findById(listingId)
                .orElseThrow(() -> new IllegalArgumentException("Venue not found"));
        if (!(listing instanceof VenueAttributes v)) throw new IllegalArgumentException("This listing isn't a venue");
        List<String> sessions = v.getPricing() == null ? VenueRateCard.SESSIONS
                : VenueRateCard.parse(v.getPricing()).sessions();
        return calendar.view(listingId, sessions, from, to);
    }

    // ── Customer: request a date ────────────────────────────

    @Transactional
    public EventBooking book(UUID customerId, UUID listingId, VenueBookingRequest req) {
        ServiceListing listing = listingRepo.findById(listingId)
                .orElseThrow(() -> new IllegalArgumentException("Venue not found"));
        if (!(listing instanceof VenueAttributes venue)) throw new IllegalArgumentException("This listing isn't a venue");
        if (listing.getStatus() != ServiceListingStatus.VERIFIED) {
            throw new IllegalStateException("This venue isn't taking bookings right now");
        }
        if (listing.getVendorUserId().equals(customerId)) throw new IllegalArgumentException("You can't book your own venue");
        if (venue.getPricing() == null) throw new IllegalStateException("This venue hasn't published prices yet");
        if (isBlank(req.customerName()) || isBlank(req.customerPhone())) {
            throw new IllegalArgumentException("Your name and phone number are required");
        }
        String occasion = isBlank(req.occasion()) ? "WEDDING" : req.occasion().trim().toUpperCase();
        if (!OCCASIONS.contains(occasion)) throw new IllegalArgumentException("Choose the occasion");

        LocalDate date = req.date();
        LocalDate today = LocalDate.now(IST);
        if (date == null) throw new IllegalArgumentException("Choose the event date");
        int leadHours = listing.getDefaultLeadTimeHours() != null ? Math.max(0, listing.getDefaultLeadTimeHours()) : 0;
        LocalDate earliest = today.plusDays(Math.max(1, (leadHours + 23) / 24));
        if (date.isBefore(earliest)) throw new IllegalArgumentException("The earliest date this venue takes is " + earliest);
        if (date.isAfter(today.plusDays(730))) throw new IllegalArgumentException("Venues can be booked up to two years ahead");

        String session = isBlank(req.session()) ? null : req.session().trim().toUpperCase();
        if (session == null) throw new IllegalArgumentException("Choose lunch, dinner or full day");
        VenueRateCard.Card card = VenueRateCard.parse(venue.getPricing());
        VenueRateCard.Estimate est = VenueRateCard.estimate(card, session,
                req.guests() == null ? 0 : req.guests(), req.packageId(), req.extraIds());
        if (est.total() < 100) throw new IllegalStateException("This venue hasn't priced this session yet — ask the venue directly");

        // Fail fast; the real check runs under a lock when the venue accepts.
        calendar.requireFree(listingId, date, session, null);

        PartnerVendor vendor = partnerVendorRepo.findByServiceListingId(listingId)
                .or(() -> partnerVendorRepo.findAllByUserId(listing.getVendorUserId()).stream().findFirst())
                .orElseThrow(() -> new IllegalStateException("This venue isn't set up to take bookings yet"));

        StorefrontPricing.Split s = StorefrontPricing.split(est.total(), commissionRateService.effectiveRate(listing));

        EventBooking booking = EventBooking.builder()
                .bookingRef(generateRef())
                .customerId(customerId)
                .chefName(listing.getBusinessName())
                .customerName(req.customerName().trim())
                .customerPhone(req.customerPhone().trim())
                .customerEmail(trimOrNull(req.customerEmail()))
                .eventType(occasion)
                .eventDate(date)
                .eventTime(SESSION_START.get(session))
                .durationHours(SESSION_HOURS.get(session))
                .guestCount(est.guests())
                .venueAddress(venueAddress(venue))
                .city(listing.getHomeCity())
                .locality(venue.getLocality())
                .pincode(listing.getHomePincode())
                .serviceListingId(listingId)
                .menuDescription(write(menuDescription(venue, session, occasion, est, s)))
                .pricePerPlatePaise(est.perPlatePaise())
                .totalFoodPaise(est.foodPaise())
                .otherAddonsPaise(est.rentalPaise() + est.extrasPaise())
                .totalAmountPaise(s.totalPaise())
                .advanceAmountPaise(s.advancePaise())
                .balanceAmountPaise(s.balancePaise())
                .platformFeePaise(s.platformFeePaise())
                .chefEarningsPaise(s.vendorPayoutPaise())
                .standardCommissionPct(commissionRateService.standardIfOwnRate(listing))
                .specialRequests(trimOrNull(req.notes()))
                .status(EventBookingStatus.INQUIRY)   // the venue confirms the date + quote first
                .build();
        EventBooking saved = eventRepo.save(booking);

        assignmentRepo.save(EventBookingVendor.builder()
                .eventBookingId(saved.getId())
                .vendorId(vendor.getId())
                .status(VendorAssignmentStatus.ASSIGNED)
                .source(EventBookingVendor.SOURCE_STOREFRONT)
                .assignedAt(OffsetDateTime.now())
                .respondBy(ReplyDeadline.of(OffsetDateTime.now(), respondHours, date, saved.getEventTime()))
                .payoutPaise(s.vendorPayoutPaise())
                .adminNotes("Venue request from /" + listing.getVendorSlug())
                .build());

        log.info("Venue request {} ref={} listing={} date={} session={} guests={} package={} estimate={}",
                saved.getId(), saved.getBookingRef(), listingId, date, session, est.guests(), est.packageId(), est.total());
        eventBookingService.publish("event.booking.created", saved);
        return saved;
    }

    // ── Venue accepted: StorefrontBookingService.acceptRequest holds the date ──

    /** Session of a venue booking's menuDescription, or null if it isn't a venue booking. */
    @SuppressWarnings("unchecked")
    static String sessionOf(String menuDescription) {
        if (menuDescription == null || menuDescription.isBlank()) return null;
        try {
            Map<String, Object> md = JSON.readValue(menuDescription, LinkedHashMap.class);
            if (!MENU_TYPE.equals(md.get("type"))) return null;
            return md.get("venue") instanceof Map<?, ?> v && ((Map<String, Object>) v).get("session") instanceof String s ? s : null;
        } catch (Exception e) {
            return null;
        }
    }

    // ── Unpaid holds lapse ──────────────────────────────────

    @Scheduled(fixedDelayString = "${services.venue.hold-check-ms:900000}", initialDelay = 180000)
    public void expireUnpaidHolds() {
        List<EventBooking> lapsed = eventRepo.findUnpaidVenueHolds(OffsetDateTime.now().minusHours(holdHours));
        for (EventBooking b : lapsed) {
            try {
                eventBookingService.adminCancelEvent(b.getId(),
                        "Advance not paid within " + holdHours + " hours of the venue confirming — the date was released");
                log.info("Venue hold {} lapsed (advance unpaid) — date released", b.getBookingRef());
            } catch (Exception e) {
                log.warn("Could not lapse venue hold {}: {}", b.getBookingRef(), e.getMessage());
            }
        }
    }

    // ── helpers ─────────────────────────────────────────────

    private static Map<String, Object> menuDescription(VenueAttributes venue, String session, String occasion,
                                                       VenueRateCard.Estimate est, StorefrontPricing.Split s) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("session", session);
        v.put("sessionLabel", VenueRateCard.label(session));
        v.put("occasion", occasion);
        v.put("venueType", venue.getVenueType());
        v.put("guests", est.guests());
        v.put("billableGuests", est.billableGuests());
        if (est.packageId() != null) {
            v.put("packageId", est.packageId());
            v.put("packageName", est.packageName());
            v.put("packageType", est.packageType());
            v.put("perPlatePaise", est.perPlatePaise());
        } else {
            v.put("venueOnly", true);
        }
        v.put("foodPaise", est.foodPaise());
        v.put("rentalPaise", est.rentalPaise());
        if (!est.extras().isEmpty()) {
            v.put("extras", est.extras().stream().map(VenueRateCard::extraMap).toList());
            v.put("extrasPaise", est.extrasPaise());
        }

        Map<String, Object> md = new LinkedHashMap<>();
        md.put("type", MENU_TYPE);
        md.put("venue", v);
        md.put("breakdown", Map.of("total", s.totalPaise(), "advance", s.advancePaise(), "balance", s.balancePaise()));
        return md;
    }

    private static String venueAddress(VenueAttributes v) {
        StringBuilder sb = new StringBuilder(v.getBusinessName());
        if (!isBlank(v.getAddress())) sb.append(", ").append(v.getAddress().trim());
        else if (!isBlank(v.getLocality())) sb.append(", ").append(v.getLocality().trim());
        if (!isBlank(v.getHomeCity())) sb.append(", ").append(v.getHomeCity().trim());
        return sb.toString();
    }

    private static String write(Object o) {
        try {
            return JSON.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException("Could not save the booking", e);
        }
    }

    private static String generateRef() {
        StringBuilder sb = new StringBuilder("VN-");
        for (int i = 0; i < 8; i++) sb.append(REF_CHARS.charAt(RANDOM.nextInt(REF_CHARS.length())));
        return sb.toString();
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }

    private static String trimOrNull(String s) { return isBlank(s) ? null : s.trim(); }
}
