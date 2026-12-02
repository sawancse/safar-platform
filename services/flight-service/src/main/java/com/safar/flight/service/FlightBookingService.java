package com.safar.flight.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.flight.adapter.FlightProvider;
import com.safar.flight.adapter.FlightProviderAdapter;
import com.safar.flight.adapter.FlightProviderRegistry;
import com.safar.flight.adapter.ProviderBookingResult;
import com.safar.flight.adapter.ProviderOfferId;
import com.safar.flight.dto.CreateFlightBookingRequest;
import com.safar.flight.dto.FlightBookingResponse;
import com.safar.flight.entity.*;
import com.safar.flight.repository.FlightBookingRepository;
import com.safar.flight.repository.FlightSearchEventRepository;
import com.safar.flight.repository.RefundApprovalRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Owns FlightBooking persistence, payment, and cancel. Delegates all
 * provider HTTP to the {@link FlightProviderAdapter} routed by the
 * {@code PROVIDER:nativeId} prefix on the offer ID.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FlightBookingService {

    private final FlightProviderRegistry registry;
    private final FlightBookingRepository bookingRepository;
    private final FlightSearchEventRepository searchEventRepository;
    private final RefundApprovalRepository refundApprovalRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final RazorpayService razorpayService;

    /** DEV ONLY: allow confirm without Razorpay when keys are unset. Default false. */
    @Value("${flight.payment.sandbox-confirm:false}")
    private boolean sandboxConfirm;

    /** Refunds at-or-below this amount auto-confirm; above goes to admin review. Per Tree-4. */
    private static final long AUTO_REFUND_THRESHOLD_PAISE = 10_00_000L;     // ₹10,000
    /** Refunds above this OR international OR group bookings get HIGH priority (4hr SLA). */
    private static final long HIGH_PRIORITY_THRESHOLD_PAISE = 50_00_000L;   // ₹50,000

    @Transactional
    public FlightBookingResponse createBooking(UUID userId, CreateFlightBookingRequest request) {
        FlightProvider provider = ProviderOfferId.provider(request.offerId());
        String nativeId = ProviderOfferId.nativeId(request.offerId());
        FlightProviderAdapter adapter = registry.get(provider);

        if (!adapter.canBook()) {
            throw new IllegalStateException(
                    "Provider " + provider + " is redirect-only. Complete booking via the partner deeplinkUrl.");
        }

        ProviderBookingResult result = adapter.book(nativeId, request, userId);
        String bookingRef = generateBookingRef();
        long platformFeePaise = Math.round(result.totalAmountPaise() * 0.02);

        FlightBooking booking;
        try {
            booking = FlightBooking.builder()
                    .userId(userId)
                    .bookingRef(bookingRef)
                    .duffelOrderId(result.externalOrderId())
                    .provider(provider.name())
                    .status(FlightBookingStatus.PENDING_PAYMENT)
                    .tripType(result.tripType() != null ? result.tripType() : TripType.ONE_WAY)
                    .cabinClass(result.cabinClass() != null ? result.cabinClass() : CabinClass.ECONOMY)
                    .departureCity(result.departureCityCode())
                    .departureCityCode(result.departureCityCode())
                    .arrivalCity(result.arrivalCityCode())
                    .arrivalCityCode(result.arrivalCityCode())
                    .departureDate(result.departureDate() != null
                            ? result.departureDate() : java.time.LocalDate.now().plusDays(1))
                    .returnDate(result.returnDate())
                    .airline(result.airline())
                    .flightNumber(result.flightNumber())
                    .isInternational(result.isInternational())
                    .passengersJson(objectMapper.writeValueAsString(request.passengers()))
                    .slicesJson(result.itinerariesJson())
                    .totalAmountPaise(result.totalAmountPaise())
                    .taxPaise(result.taxPaise())
                    .platformFeePaise(platformFeePaise)
                    .currency(result.currency())
                    .contactEmail(request.contactEmail())
                    .contactPhone(request.contactPhone())
                    .build();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize booking payload", e);
        }

        booking = bookingRepository.save(booking);
        log.info("Flight booking created: {} for user {} (provider={}, externalOrderId={})",
                bookingRef, userId, provider, result.externalOrderId());
        publishEvent("flight.booking.created", booking);
        suppressMatchingSearchEvents(userId, booking);
        return toResponse(booking);
    }

    /**
     * When a user books a route they previously searched, mark all matching
     * open search events as suppressed=BOOKED so the AbandonedSearchDetector
     * stops nudging them about a route they've already converted on.
     */
    private void suppressMatchingSearchEvents(UUID userId, FlightBooking booking) {
        try {
            if (userId == null || booking.getDepartureCityCode() == null
                    || booking.getArrivalCityCode() == null
                    || booking.getDepartureDate() == null) {
                return;
            }
            var matches = searchEventRepository
                    .findByUserIdAndOriginAndDestinationAndDepartureDateAndSuppressedFalse(
                            userId,
                            booking.getDepartureCityCode(),
                            booking.getArrivalCityCode(),
                            booking.getDepartureDate());
            for (var event : matches) {
                event.setSuppressed(true);
                event.setSuppressionReason("BOOKED");
            }
            if (!matches.isEmpty()) {
                searchEventRepository.saveAll(matches);
                log.info("Suppressed {} abandoned-search events for booking {}",
                        matches.size(), booking.getBookingRef());
            }
        } catch (Exception e) {
            log.warn("Failed to suppress matching search events (non-fatal): {}", e.getMessage());
        }
    }

    /** Amount we charge = provider fare (incl. taxes) + platform fee. Server-side only. */
    private static long chargeablePaise(FlightBooking b) {
        long total = b.getTotalAmountPaise() != null ? b.getTotalAmountPaise() : 0L;
        long fee = b.getPlatformFeePaise() != null ? b.getPlatformFeePaise() : 0L;
        return total + fee;
    }

    /**
     * Step 1 of payment: create (or reuse) a Razorpay order for this booking.
     * The amount comes from the booking row, never from the client.
     */
    @Transactional
    public Map<String, Object> createPaymentOrder(UUID userId, UUID bookingId) {
        FlightBooking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new NoSuchElementException("Booking not found: " + bookingId));
        if (!booking.getUserId().equals(userId)) {
            throw new IllegalArgumentException("Booking does not belong to this user");
        }
        if (booking.getStatus() != FlightBookingStatus.PENDING_PAYMENT) {
            throw new IllegalStateException("Booking is not in PENDING_PAYMENT status");
        }

        long amount = chargeablePaise(booking);
        Map<String, Object> resp = new HashMap<>();
        resp.put("bookingId", booking.getId().toString());
        resp.put("bookingRef", booking.getBookingRef());
        resp.put("amountPaise", amount);
        resp.put("currency", "INR");

        if (!razorpayService.isConfigured()) {
            if (!sandboxConfirm) {
                throw new IllegalStateException("Payments are not configured for flights");
            }
            resp.put("razorpayEnabled", false);
            return resp;
        }
        if (amount <= 0) {
            throw new IllegalStateException("Booking has no payable amount");
        }

        if (booking.getRazorpayOrderId() == null || booking.getRazorpayOrderId().isBlank()) {
            booking.setRazorpayOrderId(razorpayService.createOrder(amount, booking.getBookingRef()));
            bookingRepository.save(booking);
        }
        resp.put("razorpayEnabled", true);
        resp.put("razorpayKeyId", razorpayService.getKeyId());
        resp.put("razorpayOrderId", booking.getRazorpayOrderId());
        return resp;
    }

    /**
     * Step 2 of payment: verify the Razorpay checkout signature against the order
     * WE created for this booking, then confirm. Client-supplied ids are never
     * trusted on their own.
     */
    @Transactional
    public FlightBookingResponse confirmPayment(UUID userId, UUID bookingId, String razorpayOrderId,
                                                String razorpayPaymentId, String razorpaySignature) {
        FlightBooking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new NoSuchElementException("Booking not found: " + bookingId));

        if (!booking.getUserId().equals(userId)) {
            throw new IllegalArgumentException("Booking does not belong to this user");
        }
        if (booking.getStatus() != FlightBookingStatus.PENDING_PAYMENT) {
            throw new IllegalStateException("Booking is not in PENDING_PAYMENT status");
        }

        if (razorpayService.isConfigured()) {
            String expectedOrderId = booking.getRazorpayOrderId();
            if (expectedOrderId == null || !expectedOrderId.equals(razorpayOrderId)) {
                throw new IllegalArgumentException("Payment order does not match this booking");
            }
            if (!razorpayService.verifyPaymentSignature(razorpayOrderId, razorpayPaymentId, razorpaySignature)) {
                log.warn("Flight payment signature FAILED for booking {} payment {}",
                        booking.getBookingRef(), razorpayPaymentId);
                throw new IllegalArgumentException("Payment signature verification failed");
            }
        } else if (sandboxConfirm) {
            log.warn("SANDBOX flight confirm (no charge) for booking {}", booking.getBookingRef());
            razorpayOrderId = "SBX-ORDER-" + booking.getBookingRef();
            razorpayPaymentId = "SBX-PAY";
        } else {
            throw new IllegalStateException("Payments are not configured for flights");
        }

        booking.setRazorpayOrderId(razorpayOrderId);
        booking.setRazorpayPaymentId(razorpayPaymentId);
        booking.setPaymentStatus("PAID");
        booking.setStatus(FlightBookingStatus.CONFIRMED);

        booking = bookingRepository.save(booking);
        log.info("Flight booking confirmed: {} payment: {}", booking.getBookingRef(), razorpayPaymentId);
        publishEvent("flight.booking.confirmed", booking);
        return toResponse(booking);
    }

    @Transactional
    public FlightBookingResponse cancelBooking(UUID userId, UUID bookingId) {
        FlightBooking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new NoSuchElementException("Booking not found: " + bookingId));

        if (!booking.getUserId().equals(userId)) {
            throw new IllegalArgumentException("Booking does not belong to this user");
        }
        if (booking.getStatus() == FlightBookingStatus.CANCELLED
                || booking.getStatus() == FlightBookingStatus.REFUNDED) {
            throw new IllegalStateException("Booking is already cancelled/refunded");
        }

        // Route cancel to the originating provider (persisted on book).
        // Fallback to primary for legacy rows where provider was never set.
        try {
            FlightProvider bookingProvider = booking.getProvider() != null
                    ? FlightProvider.valueOf(booking.getProvider())
                    : registry.primary().providerType();
            registry.get(bookingProvider).cancel(booking.getDuffelOrderId());
        } catch (Exception e) {
            log.warn("Provider cancel failed for {}; proceeding with local cancel: {}",
                    booking.getBookingRef(), e.getMessage());
        }

        long refundPaise = booking.getTotalAmountPaise() != null ? booking.getTotalAmountPaise() : 0L;
        boolean isPaid = "PAID".equals(booking.getPaymentStatus());

        booking.setCancelledAt(Instant.now());
        booking.setCancellationReason("Cancelled by user");

        if (!isPaid) {
            // No payment to refund — straight to CANCELLED
            booking.setStatus(FlightBookingStatus.CANCELLED);
        } else if (refundPaise <= AUTO_REFUND_THRESHOLD_PAISE) {
            // Auto-refund small amounts per Tree-4 — real Razorpay refund.
            booking.setStatus(FlightBookingStatus.CANCELLED);
            refundPayment(booking, refundPaise);
        } else {
            // Above threshold → admin queue
            booking.setStatus(FlightBookingStatus.CANCELLED);
            // Refund amount stays unset until admin approves
            String priority = (refundPaise > HIGH_PRIORITY_THRESHOLD_PAISE
                    || Boolean.TRUE.equals(booking.getIsInternational())) ? "HIGH" : "NORMAL";
            RefundApproval approval = RefundApproval.builder()
                    .flightBookingId(booking.getId())
                    .userId(userId)
                    .requestedAmountPaise(refundPaise)
                    .priority(priority)
                    .reason("User-initiated cancellation")
                    .fareRule("REFUNDABLE") // TODO: derive from provider fare-rules when available
                    .status("PENDING")
                    .build();
            refundApprovalRepository.save(approval);
            log.info("Flight booking {} cancellation queued for admin approval (₹{}, priority={})",
                    booking.getBookingRef(), refundPaise / 100, priority);
        }

        booking = bookingRepository.save(booking);
        log.info("Flight booking cancelled: {}", booking.getBookingRef());
        publishEvent("flight.booking.cancelled", booking);
        return toResponse(booking);
    }

    /** Admin approves a pending refund request — confirms the payout. */
    @Transactional
    public RefundApproval approveRefund(UUID approvalId, UUID adminUserId, Long approvedAmountPaise, String notes) {
        RefundApproval approval = refundApprovalRepository.findById(approvalId)
                .orElseThrow(() -> new NoSuchElementException("Refund approval not found: " + approvalId));
        if (!"PENDING".equals(approval.getStatus())) {
            throw new IllegalStateException("Refund approval is not in PENDING status: " + approval.getStatus());
        }
        long amount = approvedAmountPaise != null && approvedAmountPaise > 0
                ? Math.min(approvedAmountPaise, approval.getRequestedAmountPaise())
                : approval.getRequestedAmountPaise();

        approval.setApprovedAmountPaise(amount);
        approval.setStatus("APPROVED");
        approval.setReviewedAt(Instant.now());
        approval.setReviewedByUserId(adminUserId);
        approval.setReviewNotes(notes);
        approval = refundApprovalRepository.save(approval);

        // Send the real refund. Approval only becomes COMPLETED once Razorpay accepts it;
        // on failure it stays APPROVED and the booking shows REFUND_FAILED for retry.
        FlightBooking booking = bookingRepository.findById(approval.getFlightBookingId())
                .orElseThrow(() -> new NoSuchElementException("Booking not found for approval " + approvalId));
        boolean ok = refundPayment(booking, amount);
        bookingRepository.save(booking);
        if (ok) {
            approval.setStatus("COMPLETED");
            approval.setCompletedAt(Instant.now());
        }
        return refundApprovalRepository.save(approval);
    }

    /** Admin cancels a booking; refunds the fare in full if it was paid. */
    @Transactional
    public FlightBooking adminCancel(UUID bookingId, String reason) {
        FlightBooking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new NoSuchElementException("Booking not found: " + bookingId));
        if (booking.getStatus() == FlightBookingStatus.CANCELLED
                || booking.getStatus() == FlightBookingStatus.REFUNDED) {
            throw new IllegalStateException("Booking already cancelled/refunded");
        }
        try {
            FlightProvider p = booking.getProvider() != null
                    ? FlightProvider.valueOf(booking.getProvider())
                    : registry.primary().providerType();
            registry.get(p).cancel(booking.getDuffelOrderId());
        } catch (Exception e) {
            log.warn("Provider cancel failed for {}; proceeding with local cancel: {}",
                    booking.getBookingRef(), e.getMessage());
        }
        booking.setStatus(FlightBookingStatus.CANCELLED);
        booking.setCancellationReason(reason != null ? reason : "Cancelled by admin");
        booking.setCancelledAt(Instant.now());
        if ("PAID".equals(booking.getPaymentStatus())) {
            refundPayment(booking, booking.getTotalAmountPaise());
        }
        booking = bookingRepository.save(booking);
        log.info("Admin cancelled flight booking: {} reason: {}", booking.getBookingRef(), reason);
        publishEvent("flight.booking.cancelled", booking);
        return booking;
    }

    /**
     * Admin refund, or retry of a failed one. Amount defaults to the fare
     * (platform fee kept) and can never exceed what the customer paid.
     */
    @Transactional
    public FlightBooking adminRefund(UUID bookingId, Long amountPaise) {
        FlightBooking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new NoSuchElementException("Booking not found: " + bookingId));
        if (booking.getStatus() != FlightBookingStatus.CANCELLED
                && booking.getStatus() != FlightBookingStatus.REFUNDED) {
            booking.setStatus(FlightBookingStatus.CANCELLED);
            booking.setCancelledAt(Instant.now());
            booking.setCancellationReason("Refunded by admin");
        }
        refundPayment(booking, amountPaise != null ? amountPaise : booking.getTotalAmountPaise());
        return bookingRepository.save(booking);
    }

    /**
     * The single place a flight refund happens. Sends the refund to Razorpay and
     * records the outcome on the booking (caller saves). Returns true on success.
     * On a Razorpay error the booking is left CANCELLED with paymentStatus
     * REFUND_FAILED + refundError, so an admin can retry via adminRefund.
     */
    boolean refundPayment(FlightBooking booking, Long requestedPaise) {
        String ps = booking.getPaymentStatus();
        if (!"PAID".equals(ps) && !"REFUND_FAILED".equals(ps)) {
            throw new IllegalStateException("Booking " + booking.getBookingRef()
                    + " has nothing to refund (payment status " + ps + ")");
        }
        if (booking.getRazorpayRefundId() != null) {
            throw new IllegalStateException("Booking " + booking.getBookingRef() + " was already refunded");
        }
        long paid = chargeablePaise(booking);
        long amount = requestedPaise != null ? requestedPaise : booking.getTotalAmountPaise();
        if (amount <= 0 || amount > paid) {
            throw new IllegalArgumentException("Refund amount must be between 1 and " + paid + " paise");
        }

        String paymentId = booking.getRazorpayPaymentId();
        booking.setRefundAmountPaise(amount);
        try {
            String refundId;
            if (paymentId != null && paymentId.startsWith("SBX-")) {
                refundId = "SBX-REFUND";   // dev sandbox booking, no money moved
            } else if (!razorpayService.isConfigured()) {
                throw new IllegalStateException("Razorpay keys are not configured");
            } else if (paymentId == null || paymentId.isBlank()) {
                throw new IllegalStateException("Booking has no Razorpay payment id");
            } else {
                refundId = razorpayService.refund(paymentId, amount, booking.getBookingRef());
            }
            booking.setRazorpayRefundId(refundId);
            booking.setRefundError(null);
            booking.setRefundedAt(Instant.now());
            booking.setPaymentStatus("REFUND_INITIATED");
            booking.setStatus(FlightBookingStatus.REFUNDED);
            log.info("Flight booking {} refunded ₹{} (refund {})",
                    booking.getBookingRef(), amount / 100, refundId);
            return true;
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.toString() : e.getMessage();
            booking.setPaymentStatus("REFUND_FAILED");
            booking.setRefundError(msg.length() > 500 ? msg.substring(0, 500) : msg);
            log.error("Flight booking {} refund of ₹{} FAILED: {}",
                    booking.getBookingRef(), amount / 100, msg);
            return false;
        }
    }

    /** Admin rejects a refund request — booking stays CANCELLED but no refund. */
    @Transactional
    public RefundApproval rejectRefund(UUID approvalId, UUID adminUserId, String notes) {
        RefundApproval approval = refundApprovalRepository.findById(approvalId)
                .orElseThrow(() -> new NoSuchElementException("Refund approval not found: " + approvalId));
        if (!"PENDING".equals(approval.getStatus())) {
            throw new IllegalStateException("Refund approval is not in PENDING status: " + approval.getStatus());
        }
        approval.setStatus("REJECTED");
        approval.setReviewedAt(Instant.now());
        approval.setReviewedByUserId(adminUserId);
        approval.setReviewNotes(notes);
        return refundApprovalRepository.save(approval);
    }

    public Page<FlightBookingResponse> getMyBookings(UUID userId, Pageable pageable) {
        return bookingRepository.findByUserId(userId, pageable).map(this::toResponse);
    }

    public FlightBookingResponse getBooking(UUID userId, UUID bookingId) {
        FlightBooking booking = bookingRepository.findById(bookingId)
                .filter(b -> b.getUserId().equals(userId))
                // Same 404 for "missing" and "not yours" so ids can't be probed.
                .orElseThrow(() -> new NoSuchElementException("Booking not found: " + bookingId));
        return toResponse(booking);
    }

    // ─── Helpers ────────────────────────────────────────────────────

    private String generateBookingRef() {
        return "SF-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    /**
     * Pax count from the persisted passengersJson array. Used by the
     * cross-vertical Trip engine downstream — GROUP rules ("4+ pax wedding
     * bundle") only fire when this is set correctly.
     */
    private int parsePassengerCount(String passengersJson) {
        if (passengersJson == null || passengersJson.isBlank()) return 1;
        try {
            var node = objectMapper.readTree(passengersJson);
            return node.isArray() ? Math.max(1, node.size()) : 1;
        } catch (Exception e) {
            return 1;
        }
    }

    private FlightBookingResponse toResponse(FlightBooking b) {
        return new FlightBookingResponse(
                b.getId(), b.getUserId(), b.getBookingRef(), b.getDuffelOrderId(),
                b.getStatus(), b.getTripType(), b.getCabinClass(),
                b.getDepartureCity(), b.getDepartureCityCode(),
                b.getArrivalCity(), b.getArrivalCityCode(),
                b.getDepartureDate(), b.getReturnDate(),
                b.getAirline(), b.getFlightNumber(), b.getIsInternational(),
                b.getPassengersJson(), b.getSlicesJson(),
                b.getTotalAmountPaise(), b.getTaxPaise(), b.getPlatformFeePaise(),
                b.getCurrency(), b.getRazorpayOrderId(), b.getRazorpayPaymentId(),
                b.getPaymentStatus(), b.getContactEmail(), b.getContactPhone(),
                b.getCancellationReason(), b.getCancelledAt(), b.getRefundAmountPaise(),
                b.getCreatedAt(), b.getUpdatedAt()
        );
    }

    private void publishEvent(String topic, FlightBooking booking) {
        try {
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("bookingId", booking.getId().toString());
            event.put("bookingRef", booking.getBookingRef());
            event.put("userId", booking.getUserId().toString());
            event.put("status", booking.getStatus().name());
            event.put("totalAmountPaise", booking.getTotalAmountPaise());
            event.put("taxPaise", booking.getTaxPaise());
            event.put("platformFeePaise", booking.getPlatformFeePaise());
            event.put("currency", Optional.ofNullable(booking.getCurrency()).orElse("INR"));
            event.put("airline", Optional.ofNullable(booking.getAirline()).orElse(""));
            event.put("flightNumber", Optional.ofNullable(booking.getFlightNumber()).orElse(""));
            event.put("departureCity", Optional.ofNullable(booking.getDepartureCity()).orElse(""));
            event.put("departureCityCode", Optional.ofNullable(booking.getDepartureCityCode()).orElse(""));
            event.put("arrivalCity", Optional.ofNullable(booking.getArrivalCity()).orElse(""));
            event.put("arrivalCityCode", Optional.ofNullable(booking.getArrivalCityCode()).orElse(""));
            event.put("departureDate", booking.getDepartureDate().toString());
            event.put("returnDate", booking.getReturnDate() != null ? booking.getReturnDate().toString() : "");
            event.put("tripType", booking.getTripType().name());
            event.put("isInternational", booking.getIsInternational());
            event.put("contactEmail", Optional.ofNullable(booking.getContactEmail()).orElse(""));
            event.put("contactPhone", Optional.ofNullable(booking.getContactPhone()).orElse(""));
            event.put("passengerCount", parsePassengerCount(booking.getPassengersJson()));
            if (booking.getRefundAmountPaise() != null) event.put("refundAmountPaise", booking.getRefundAmountPaise());
            if (booking.getPaymentStatus() != null) event.put("paymentStatus", booking.getPaymentStatus());

            kafkaTemplate.send(topic, booking.getId().toString(), objectMapper.writeValueAsString(event));
        } catch (Exception e) {
            log.error("Failed to publish Kafka event: {}", topic, e);
        }
    }
}
