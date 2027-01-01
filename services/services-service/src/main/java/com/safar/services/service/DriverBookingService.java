package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.dto.DriverBookingRequest;
import com.safar.services.entity.DriverAttributes;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.ServiceListingAvailability;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.ServiceListingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.PartnerVendorRepository;
import com.safar.services.repository.ServiceListingAvailabilityRepository;
import com.safar.services.repository.ServiceListingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Trips booked with a specific driver partner, priced from the partner's rate card.
 *
 * Flow (reuses the storefront request flow):
 *   1. book()   – customer sends a request with an estimate (INQUIRY, partner has respond-hours).
 *   2. partner accepts, keeping or revising the estimate (StorefrontBookingService.accept)
 *      → CONFIRMED, customer pays the advance.
 *   3. settle() – at trip end the partner enters the odometer readings (+ tolls / parking
 *      they paid). The bill is recomputed from the same rate card with the real km, keeping
 *      any revision the partner made at accept as a ratio. Balance = final − advance; if the
 *      advance was more than the final bill, the difference is flagged as a refund due.
 *   4. complete-as-vendor requires a settlement for these bookings.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DriverBookingService {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String REF_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final Set<String> CUSTOMER_CAR_TYPES = Set.of("HATCHBACK", "SEDAN", "SUV", "LUXURY");
    static final long MAX_PASS_THROUGH_PAISE = 50_000_00;   // tolls + parking cap: ₹50,000

    @org.springframework.beans.factory.annotation.Value("${services.direct-booking.respond-hours:12}")
    private long respondHours = 12;

    private final ServiceListingRepository listingRepo;
    private final ServiceListingAvailabilityRepository availabilityRepo;
    private final PartnerVendorRepository partnerVendorRepo;
    private final EventBookingRepository eventRepo;
    private final EventBookingVendorRepository assignmentRepo;
    private final CommissionRateService commissionRateService;
    private final EventBookingService eventBookingService;
    private final org.springframework.kafka.core.KafkaTemplate<String, String> kafka;

    // ── Customer: request a trip ─────────────────────────────

    @Transactional
    public EventBooking book(UUID customerId, UUID listingId, DriverBookingRequest req) {
        ServiceListing listing = listingRepo.findById(listingId)
                .orElseThrow(() -> new IllegalArgumentException("Driver partner not found"));
        if (!(listing instanceof DriverAttributes driver)) throw new IllegalArgumentException("This partner doesn't offer drivers");
        if (listing.getStatus() != ServiceListingStatus.VERIFIED) {
            throw new IllegalStateException("This partner isn't taking bookings right now");
        }
        if (listing.getVendorUserId().equals(customerId)) throw new IllegalArgumentException("You can't book your own listing");
        if (driver.getRateCard() == null) throw new IllegalStateException("This partner hasn't published rates yet");
        if (isBlank(req.pickupAddress())) throw new IllegalArgumentException("Pickup address is required");
        if (isBlank(req.customerName()) || isBlank(req.customerPhone())) {
            throw new IllegalArgumentException("Your name and phone number are required");
        }
        String pickup = isBlank(req.pickupTime()) ? null : req.pickupTime().trim();
        if (pickup == null || !pickup.matches("([01]\\d|2[0-3]):[0-5]\\d")) throw new IllegalArgumentException("Choose a pickup time");

        LocalDate date = req.date();
        LocalDate today = LocalDate.now(IST);
        if (date == null) throw new IllegalArgumentException("Choose the trip date");
        int leadHours = listing.getDefaultLeadTimeHours() != null ? Math.max(0, listing.getDefaultLeadTimeHours()) : 0;
        LocalDate earliest = today.plusDays((leadHours + 23) / 24);
        if (date.isBefore(earliest)) throw new IllegalArgumentException("This partner needs " + leadHours + "h notice — the earliest date is " + earliest);
        if (date.isAfter(today.plusDays(365))) throw new IllegalArgumentException("Bookings can be made up to a year ahead");

        String mode = upper(req.mode());
        boolean local = "LOCAL".equals(mode);
        int hours = req.hours() == null ? 0 : req.hours();
        int days = local ? 1 : (req.days() == null ? 0 : req.days());
        int km = req.estKm() == null ? 0 : req.estKm();
        String destination = trimOrNull(req.destination());
        if (!local) {
            if (destination == null) throw new IllegalArgumentException("Enter the destination");
            if (destination.length() > 100) throw new IllegalArgumentException("Destination is too long");
        }
        LocalDate end = date.plusDays(days - 1L);
        for (ServiceListingAvailability a : availabilityRepo.findByServiceListingIdAndDateBetweenOrderByDate(listingId, date, end)) {
            if ("BLACKOUT".equalsIgnoreCase(a.getStatus())) {
                throw new IllegalArgumentException("The partner is unavailable on " + a.getDate() + " — pick other dates");
            }
        }
        ServiceCoverage.Result cov = ServiceCoverage.check(listing, req.city(), req.pincode());
        if (cov.status() == ServiceCoverage.Status.NOT_SERVED) throw new IllegalArgumentException(cov.message() + ". Pick another partner.");
        if (cov.status() == ServiceCoverage.Status.NEED_LOCATION) throw new IllegalArgumentException(cov.message());

        String service = upper(req.service());
        DriverRateCard.Card card = DriverRateCard.parse(driver.getRateCard());
        DriverRateCard.Trip trip = new DriverRateCard.Trip(service, req.carId(), mode, hours, days, km, pickup);
        DriverRateCard.Estimate est = DriverRateCard.estimate(card, trip, card.offerFor(date));

        Map<String, Object> customerCar = null;
        if ("DRIVER_ONLY".equals(service)) {
            String ct = upper(req.customerCarType());
            String tr = upper(req.customerTransmission());
            if (!CUSTOMER_CAR_TYPES.contains(ct)) throw new IllegalArgumentException("Tell us your car type");
            if (!"MANUAL".equals(tr) && !"AUTOMATIC".equals(tr)) throw new IllegalArgumentException("Tell us if your car is manual or automatic");
            customerCar = Map.of("carType", ct, "transmission", tr);
        }

        PartnerVendor vendor = partnerVendorRepo.findByServiceListingId(listingId)
                .or(() -> partnerVendorRepo.findAllByUserId(listing.getVendorUserId()).stream().findFirst())
                .orElseThrow(() -> new IllegalStateException("This partner isn't set up to take bookings yet"));

        StorefrontPricing.Split s = StorefrontPricing.split(est.total(), commissionRateService.effectiveRate(listing));
        Map<String, Object> md = menuDescription(listing, card, trip, est, s, destination, customerCar, card.offerFor(date));

        EventBooking booking = EventBooking.builder()
                .bookingRef(generateRef())
                .customerId(customerId)
                .chefName(listing.getBusinessName())
                .customerName(req.customerName().trim())
                .customerPhone(req.customerPhone().trim())
                .customerEmail(trimOrNull(req.customerEmail()))
                .eventType(local ? "DRIVER_LOCAL" : "DRIVER_OUTSTATION")
                .eventDate(date)
                .eventTime(pickup)
                .durationHours(local ? hours : days * 24)
                .guestCount(1)
                .venueAddress(req.pickupAddress().trim())
                .city(trimOrNull(req.city()) != null ? req.city().trim() : listing.getHomeCity())
                .pincode(trimOrNull(req.pincode()))
                .serviceListingId(listingId)
                .menuDescription(write(md))
                .pricePerPlatePaise(0L)
                .totalFoodPaise(0L)
                .otherAddonsPaise(s.totalPaise())
                .totalAmountPaise(s.totalPaise())
                .advanceAmountPaise(s.advancePaise())
                .balanceAmountPaise(s.balancePaise())
                .platformFeePaise(s.platformFeePaise())
                .chefEarningsPaise(s.vendorPayoutPaise())
                .standardCommissionPct(commissionRateService.standardIfOwnRate(listing))
                .specialRequests(trimOrNull(req.notes()))
                .status(EventBookingStatus.INQUIRY)   // partner reviews the estimate first
                .build();
        EventBooking saved = eventRepo.save(booking);

        assignmentRepo.save(EventBookingVendor.builder()
                .eventBookingId(saved.getId())
                .vendorId(vendor.getId())
                .status(VendorAssignmentStatus.ASSIGNED)
                .source(EventBookingVendor.SOURCE_STOREFRONT)
                .assignedAt(OffsetDateTime.now())
                .respondBy(ReplyDeadline.of(OffsetDateTime.now(), respondHours, date, pickup))
                .payoutPaise(s.vendorPayoutPaise())
                .adminNotes("Driver trip request from /" + listing.getVendorSlug())
                .build());

        log.info("Driver trip request {} ref={} listing={} service={} mode={} km={} estimate={}",
                saved.getId(), saved.getBookingRef(), listingId, service, mode, km, est.total());
        eventBookingService.publish("event.booking.created", saved);
        return saved;
    }

    // ── Partner: settle the final bill from the odometer ────

    public record Settlement(Integer startKm, Integer endKm, Integer hours, Integer days,
                             Long tollsPaise, Long parkingPaise, String note) {}

    @Transactional
    @SuppressWarnings("unchecked")
    public EventBooking settle(UUID vendorUserId, UUID bookingId, Settlement in) {
        EventBooking b = eventRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        Set<UUID> stubIds = new java.util.HashSet<>();
        partnerVendorRepo.findAllByUserId(vendorUserId).forEach(v -> stubIds.add(v.getId()));
        boolean assigned = assignmentRepo.findByEventBookingIdOrderByCreatedAtDesc(bookingId).stream()
                .anyMatch(v -> stubIds.contains(v.getVendorId()) && v.getStatus() != VendorAssignmentStatus.CANCELLED);
        if (!assigned) throw new IllegalStateException("You are not assigned to this booking");
        if (b.getStatus() != EventBookingStatus.ADVANCE_PAID && b.getStatus() != EventBookingStatus.IN_PROGRESS) {
            throw new IllegalArgumentException("The final bill can be entered once the trip has started (advance paid)");
        }
        if (b.getBalancePaidAt() != null) throw new IllegalStateException("The customer has already paid the balance");

        Map<String, Object> md = read(b.getMenuDescription());
        if (!Boolean.TRUE.equals(md.get("partnerQuote")) || !(md.get("trip") instanceof Map<?, ?> tripMap)
                || !(md.get("rates") instanceof Map<?, ?> rates)) {
            throw new IllegalArgumentException("This booking isn't billed by rate card");
        }
        Map<String, Object> t = (Map<String, Object>) tripMap;
        Map<String, Object> prevRefund = refundOf(md);
        if (prevRefund != null && !REFUND_FAILED.equals(prevRefund.get("status"))) {
            throw new IllegalStateException("A refund of " + DriverRateCard.rupees(num(prevRefund.get("amountPaise")))
                    + " has already been sent to the customer for this trip, so the bill can't be changed. Contact support.");
        }

        if (in.startKm() == null || in.endKm() == null) throw new IllegalArgumentException("Enter the start and end odometer readings");
        if (in.startKm() < 0 || in.endKm() < in.startKm()) throw new IllegalArgumentException("End reading must be at or above the start reading");
        int km = in.endKm() - in.startKm();
        String mode = String.valueOf(t.get("mode"));
        boolean local = "LOCAL".equals(mode);
        int hours = in.hours() != null ? in.hours() : num(t.get("hours"));
        int days = local ? 1 : (in.days() != null ? in.days() : num(t.get("days")));
        long tolls = in.tollsPaise() == null ? 0 : in.tollsPaise();
        long parking = in.parkingPaise() == null ? 0 : in.parkingPaise();
        if (tolls < 0 || parking < 0 || tolls + parking > MAX_PASS_THROUGH_PAISE) {
            throw new IllegalArgumentException("Tolls + parking must be between ₹0 and ₹50,000");
        }
        boolean withCar = "WITH_CAR".equals(t.get("service"));
        if (!withCar && tolls + parking > 0) {
            throw new IllegalArgumentException("Tolls and parking for the customer's own car are paid by the customer directly");
        }
        String note = trimOrNull(in.note());
        if (note != null && note.length() > 500) throw new IllegalArgumentException("Keep the note under 500 characters");

        // Same rate card snapshot the estimate used; real km / hours / days.
        DriverRateCard.Card card = DriverRateCard.parse((Map<String, Object>) rates);
        DriverRateCard.Trip actual = new DriverRateCard.Trip(String.valueOf(t.get("service")),
                (String) t.get("carId"), mode, hours, days, km, b.getEventTime());
        DriverRateCard.Estimate fin = DriverRateCard.estimate(card, actual, card.offer());   // snapshot has an offer only if this trip got it

        // Keep the partner's accept-time revision as a ratio (e.g. quoted 10% under the card → final 10% under).
        long estimated = md.get("estimate") instanceof Map<?, ?> e ? num(((Map<String, Object>) e).get("total")) : 0;
        long quoted = md.get("quote") instanceof Map<?, ?> q ? num(((Map<String, Object>) q).get("quotedPaise")) : estimated;
        double factor = estimated > 0 && quoted > 0 ? (double) quoted / estimated : 1.0;
        long service = Math.round(fin.total() * factor);
        long finalTotal = service + tolls + parking;

        long advance = b.getAdvanceAmountPaise() == null ? 0 : b.getAdvanceAmountPaise();
        long due = finalTotal - advance;
        long refundDue = Math.max(0, -due);

        ServiceListing listing = b.getServiceListingId() == null ? null : listingRepo.findById(b.getServiceListingId()).orElse(null);
        BigDecimal rate = CommissionRateService.agreedRate(b);   // not today's: the trip was booked at this rate
        if (rate == null && listing != null) rate = commissionRateService.effectiveRate(listing);
        long fee = service > 0 ? StorefrontPricing.split(service, rate).platformFeePaise() : 0;

        long payoutBefore = VendorPayout.defaultFor(b);
        b.setTotalAmountPaise(finalTotal);
        b.setOtherAddonsPaise(finalTotal);
        b.setBalanceAmountPaise(Math.max(0, due));
        b.setPlatformFeePaise(fee);
        b.setChefEarningsPaise(finalTotal - fee);   // tolls / parking pass straight to the partner

        Map<String, Object> st = new LinkedHashMap<>();
        st.put("startKm", in.startKm());
        st.put("endKm", in.endKm());
        st.put("km", km);
        st.put(local ? "hours" : "days", local ? hours : days);
        st.put("bill", fin.toMap());
        if (factor != 1.0) st.put("quoteFactor", Math.round(factor * 10000) / 10000.0);
        st.put("servicePaise", service);
        st.put("tollsPaise", tolls);
        st.put("parkingPaise", parking);
        st.put("finalTotalPaise", finalTotal);
        st.put("advancePaidPaise", advance);
        st.put("balancePaise", Math.max(0, due));
        if (refundDue > 0) {
            st.put("refundDuePaise", refundDue);
            // Automatic refund of the difference to the original payment (payment-service, via Kafka).
            Map<String, Object> refund = new LinkedHashMap<>();
            refund.put("status", REFUND_REQUESTED);
            refund.put("amountPaise", refundDue);
            refund.put("requestedAt", OffsetDateTime.now().toString());
            refund.put("attempts", 1);
            st.put("refund", refund);
        }
        if (note != null) st.put("note", note);
        st.put("at", OffsetDateTime.now().toString());
        md.put("settlement", st);
        md.put("breakdown", Map.of("total", finalTotal, "advance", advance, "balance", Math.max(0, due)));
        b.setMenuDescription(write(md));

        EventBooking saved = eventRepo.save(b);
        VendorPayout.priceChanged(assignmentRepo, saved, payoutBefore, true);   // extra km, tolls and parking reach the partner
        log.info("Driver trip {} settled by vendor user={} km={} final={} advance={} refundDue={}",
                bookingId, vendorUserId, km, finalTotal, advance, refundDue);
        if (refundDue > 0) sendRefundAfterCommit(saved, refundDue);
        afterCommit(() -> eventBookingService.publish("event.booking.settled", saved));   // customer: final bill in-app + SMS
        return saved;
    }

    // ── Automatic refund when the advance exceeds the final bill ──

    static final String REFUND_REQUESTED = "REQUESTED";
    static final String REFUND_PROCESSED = "PROCESSED";
    static final String REFUND_FAILED = "FAILED";
    static final int MAX_AUTO_ATTEMPTS = 3;

    @SuppressWarnings("unchecked")
    static Map<String, Object> refundOf(Map<String, Object> md) {
        return md.get("settlement") instanceof Map<?, ?> st && ((Map<String, Object>) st).get("refund") instanceof Map<?, ?> r
                ? (Map<String, Object>) r : null;
    }

    /** Ask payment-service to refund, only once this transaction has committed (no refund for a rolled-back bill). */
    private void sendRefundAfterCommit(EventBooking b, long amountPaise) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bookingId", b.getId().toString());
        m.put("bookingRef", b.getBookingRef());
        m.put("razorpayPaymentId", b.getAdvanceRazorpayPaymentId());
        m.put("razorpayOrderId", b.getAdvanceRazorpayOrderId());
        m.put("amountPaise", amountPaise);
        m.put("reason", "Trip settlement " + b.getBookingRef());
        m.put("type", "DRIVER_SETTLEMENT");
        String json = write(m);
        Runnable send = () -> {
            try {
                kafka.send("event.booking.refund.requested", b.getId().toString(), json);
                log.info("Refund requested for driver trip {}: {} paise", b.getBookingRef(), amountPaise);
            } catch (Exception e) {
                log.warn("Refund request for {} not sent ({}); the retry job will resend it", b.getBookingRef(), e.getMessage());
            }
        };
        afterCommit(send);
    }

    /** Run once the current transaction commits (immediately when there is none). */
    private static void afterCommit(Runnable r) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { r.run(); }
                    });
        } else {
            r.run();
        }
    }

    /** payment-service's answer: PROCESSED | FAILED | PENDING (an earlier attempt still in flight). */
    @org.springframework.kafka.annotation.KafkaListener(topics = "event.booking.refund.result", groupId = "services-refund-result")
    @Transactional
    public void onRefundResult(String message) {
        Map<String, Object> r = read(message);
        Object type = r.get("type");
        if (type != null && !"DRIVER_SETTLEMENT".equals(type)) return;   // e.g. appliance deposit refunds (DepositService)
        UUID id;
        try { id = UUID.fromString(String.valueOf(r.get("bookingId"))); } catch (Exception e) { return; }
        eventRepo.findById(id).ifPresent(b -> applyRefundResult(b, r));
    }

    void applyRefundResult(EventBooking b, Map<String, Object> result) {
        Map<String, Object> md = read(b.getMenuDescription());
        Map<String, Object> refund = refundOf(md);
        if (refund == null) return;
        String status = String.valueOf(result.get("status"));
        if (REFUND_PROCESSED.equals(status)) {
            refund.put("status", REFUND_PROCESSED);
            refund.put("processedAt", OffsetDateTime.now().toString());
            if (result.get("refundId") != null) refund.put("refundId", result.get("refundId"));
            if (result.get("gatewayRefundId") != null) refund.put("gatewayRefundId", result.get("gatewayRefundId"));
            refund.remove("error");
        } else if (REFUND_FAILED.equals(status)) {
            refund.put("status", REFUND_FAILED);
            refund.put("error", String.valueOf(result.getOrDefault("error", "Refund failed")));
            refund.put("failedAt", OffsetDateTime.now().toString());
        } else {
            return;   // PENDING: leave REQUESTED; the retry job re-asks later
        }
        b.setMenuDescription(write(md));
        EventBooking saved = eventRepo.save(b);
        log.info("Driver trip {} refund {}: {}", b.getBookingRef(), refund.get("status"), refund.get("error"));
        if (REFUND_PROCESSED.equals(refund.get("status"))) {
            afterCommit(() -> eventBookingService.publish("event.booking.refunded", saved));   // customer: in-app + SMS
        } else {
            RefundAlert.send(kafka, b.getId(), b.getBookingRef(), "Trip refund (advance was more than the final bill)",
                    num(refund.get("amountPaise")), num(refund.get("attempts")), MAX_AUTO_ATTEMPTS,
                    String.valueOf(refund.get("error")), "service-bookings");
        }
    }

    /**
     * Re-sends refund requests that got no answer (Kafka down, lost message) and retries
     * failed ones a few times. Safe: payment-service refunds at most once per booking.
     */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelayString = "${services.driver-refund.retry-ms:1800000}", initialDelay = 300000)
    @Transactional
    public void retryRefunds() {
        OffsetDateTime cutoff = OffsetDateTime.now().minusMinutes(30);
        for (EventBooking b : eventRepo.findDriverTripsWithOpenRefund()) {
            Map<String, Object> md = read(b.getMenuDescription());
            Map<String, Object> refund = refundOf(md);
            if (refund == null) continue;
            int attempts = num(refund.get("attempts"));
            String last = String.valueOf(refund.getOrDefault("failedAt", refund.get("requestedAt")));
            boolean due;
            try { due = OffsetDateTime.parse(last).isBefore(cutoff); } catch (Exception e) { due = true; }
            if (!due || attempts >= MAX_AUTO_ATTEMPTS) continue;
            resend(b, md, refund, attempts + 1);
        }
    }

    /** Admin: retry a failed refund now (ignores the automatic attempt limit). */
    @Transactional
    public EventBooking retryRefund(UUID bookingId) {
        EventBooking b = eventRepo.findById(bookingId).orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        Map<String, Object> md = read(b.getMenuDescription());
        Map<String, Object> refund = refundOf(md);
        if (refund == null) throw new IllegalArgumentException("This booking has no refund to retry");
        if (REFUND_PROCESSED.equals(refund.get("status"))) throw new IllegalStateException("The refund was already processed");
        return resend(b, md, refund, num(refund.get("attempts")) + 1);
    }

    private EventBooking resend(EventBooking b, Map<String, Object> md, Map<String, Object> refund, int attempt) {
        refund.put("status", REFUND_REQUESTED);
        refund.put("attempts", attempt);
        refund.put("requestedAt", OffsetDateTime.now().toString());
        refund.remove("failedAt");
        b.setMenuDescription(write(md));
        EventBooking saved = eventRepo.save(b);
        sendRefundAfterCommit(saved, num(refund.get("amountPaise")));
        return saved;
    }

    /** True for rate-card driver bookings that still need the odometer settlement before completion. */
    public static boolean needsSettlement(String menuDescription) {
        Map<String, Object> md = read(menuDescription);
        return Boolean.TRUE.equals(md.get("partnerQuote")) && !(md.get("settlement") instanceof Map<?, ?>);
    }

    // ── helpers ──────────────────────────────────────────────

    private static Map<String, Object> menuDescription(ServiceListing l, DriverRateCard.Card card, DriverRateCard.Trip trip,
                                                       DriverRateCard.Estimate est, StorefrontPricing.Split s,
                                                       String destination, Map<String, Object> customerCar,
                                                       DriverRateCard.Offer offer) {
        boolean local = "LOCAL".equals(trip.mode());
        boolean withCar = "WITH_CAR".equals(trip.service());
        Map<String, Object> md = new LinkedHashMap<>();
        md.put("type", "DRIVER_HIRE");
        md.put("source", "STOREFRONT");
        md.put("bookingMode", "REQUEST_FIRST");
        md.put("partnerQuote", true);
        md.put("listingId", l.getId().toString());
        md.put("vendorSlug", l.getVendorSlug());
        md.put("businessName", l.getBusinessName());
        // Fields the generic driver display helpers read
        md.put("mode", trip.mode());
        md.put("modeLabel", local ? "In-city" : "Outstation");
        md.put("count", 1);
        if (local) md.put("hours", trip.hours()); else md.put("days", trip.days());
        if (destination != null) md.put("destination", destination);
        md.put("estKm", trip.km());
        md.put("pickupSlot", trip.pickupSlot());

        Map<String, Object> t = new LinkedHashMap<>();
        t.put("service", trip.service());
        if (trip.carId() != null) t.put("carId", trip.carId());
        t.put("mode", trip.mode());
        t.put("hours", trip.hours());
        t.put("days", trip.days());
        t.put("estKm", trip.km());
        md.put("trip", t);

        // Snapshot only the rates this trip uses, so later rate-card edits can't change the bill.
        Map<String, Object> rates = new LinkedHashMap<>();
        if (withCar) {
            DriverRateCard.Car car = card.car(trip.carId()).withoutPhotos();
            rates.put("cars", java.util.List.of(DriverRateCard.carMap(car)));
            md.put("serviceLabel", "Car with driver");
            md.put("car", DriverRateCard.carMap(car));
            md.put("carTypeLabel", car.name());
        } else {
            rates.put("driverOnly", DriverRateCard.toMap(new DriverRateCard.Card(card.driverOnly(), java.util.List.of(), null)).get("driverOnly"));
            rates.put("cars", java.util.List.of());
            md.put("serviceLabel", "Driver for your car");
            md.put("customerCar", customerCar);
            md.put("carTypeLabel", switch (String.valueOf(customerCar.get("carType"))) {
                case "HATCHBACK" -> "Hatchback";
                case "SEDAN" -> "Sedan";
                case "SUV" -> "SUV";
                default -> "Luxury";
            });
            md.put("transmission", customerCar.get("transmission"));
        }
        if (offer != null) {
            rates.put("offer", offer.toMap());
            md.put("offer", offer.toMap());
        }
        md.put("rates", rates);
        md.put("estimate", est.toMap());
        md.put("summary", (withCar ? md.get("carTypeLabel") + " with driver" : "Driver for your car") + ", "
                + (local ? trip.hours() + " hrs in the city" : trip.days() + " day(s) to " + destination)
                + ", ~" + trip.km() + " km");
        md.put("breakdown", Map.of("total", s.totalPaise(), "advance", s.advancePaise(), "balance", s.balancePaise()));
        return md;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> read(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        try {
            return JSON.readValue(json, LinkedHashMap.class);
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private static String write(Map<String, Object> md) {
        try {
            return JSON.writeValueAsString(md);
        } catch (Exception e) {
            throw new IllegalStateException("Could not save booking details", e);
        }
    }

    private static int num(Object o) {
        if (o instanceof Number n) return n.intValue();
        try { return o == null ? 0 : Integer.parseInt(o.toString()); } catch (NumberFormatException e) { return 0; }
    }

    private static String generateRef() {
        StringBuilder sb = new StringBuilder("DR-");
        for (int i = 0; i < 8; i++) sb.append(REF_CHARS.charAt(RANDOM.nextInt(REF_CHARS.length())));
        return sb.toString();
    }

    private static String upper(String s) { return s == null ? null : s.trim().toUpperCase(); }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }

    private static String trimOrNull(String s) { return isBlank(s) ? null : s.trim(); }
}
