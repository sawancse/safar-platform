package com.safar.payment.controller;

import com.safar.payment.entity.Payment;
import com.safar.payment.service.BookingPaymentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Service-to-service payment endpoints (blocked at the API gateway).
 *
 *   POST /api/v1/internal/payments/confirm-event-payment
 *        {bookingId, razorpayOrderId, razorpayPaymentId, minAmountPaise}
 *        → 200 {razorpayPaymentId, status, amountPaise}   payment checked with Razorpay + recorded
 *        → 400 {error}                                      payment doesn't check out
 */
@RestController
@RequestMapping("/api/v1/internal/payments")
@RequiredArgsConstructor
public class InternalPaymentController {

    private final BookingPaymentService bookingPaymentService;

    private final com.safar.payment.repository.PaymentRepository paymentRepo;

    public record BookingIds(java.util.List<UUID> bookingIds) {}

    /**
     * Captured Razorpay payments for these bookings: lets services-service mark a booking
     * paid when the customer paid but closed the browser before confirming.
     */
    @PostMapping("/captured-for-bookings")
    public ResponseEntity<java.util.List<Map<String, Object>>> capturedForBookings(@RequestBody BookingIds req) {
        java.util.List<Map<String, Object>> out = new java.util.ArrayList<>();
        if (req == null || req.bookingIds() == null || req.bookingIds().isEmpty()) return ResponseEntity.ok(out);
        if (req.bookingIds().size() > 500) return ResponseEntity.badRequest().build();
        for (Payment p : paymentRepo.findByBookingIdInAndStatusAndRazorpayPaymentIdIsNotNull(
                req.bookingIds(), com.safar.payment.entity.enums.PaymentStatus.CAPTURED)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("bookingId", p.getBookingId());
            m.put("razorpayOrderId", p.getRazorpayOrderId());
            m.put("razorpayPaymentId", p.getRazorpayPaymentId());
            m.put("amountPaise", p.getAmountPaise());
            m.put("capturedAt", p.getCapturedAt());
            out.add(m);
        }
        return ResponseEntity.ok(out);
    }

    public record ConfirmEventPayment(UUID bookingId, String razorpayOrderId, String razorpayPaymentId, Long minAmountPaise) {}

    @PostMapping("/confirm-event-payment")
    public ResponseEntity<Map<String, Object>> confirmEventPayment(@RequestBody ConfirmEventPayment req) {
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            Payment p = bookingPaymentService.confirmEventPayment(req.bookingId(), req.razorpayOrderId(),
                    req.razorpayPaymentId(), req.minAmountPaise() == null ? 0 : req.minAmountPaise());
            out.put("razorpayPaymentId", p.getRazorpayPaymentId());
            out.put("status", p.getStatus().name());
            out.put("amountPaise", p.getAmountPaise());
            return ResponseEntity.ok(out);
        } catch (IllegalArgumentException e) {
            out.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(out);
        } catch (Exception e) {
            out.put("error", "Couldn't check the payment with Razorpay: " + e.getMessage());
            return ResponseEntity.status(502).body(out);
        }
    }
}
