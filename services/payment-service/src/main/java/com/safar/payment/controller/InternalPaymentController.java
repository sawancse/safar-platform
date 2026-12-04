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
