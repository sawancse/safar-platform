package com.safar.payment.service;

import com.safar.payment.dto.RefundRequest;
import com.safar.payment.entity.Payment;
import com.safar.payment.entity.RefundRecord;
import com.safar.payment.entity.enums.PaymentStatus;
import com.safar.payment.entity.enums.RefundStatus;
import com.safar.payment.entity.enums.RefundType;
import com.safar.payment.repository.PaymentRepository;
import com.safar.payment.repository.RefundRecordRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class RefundService {

    private final RefundRecordRepository refundRecordRepo;
    private final PaymentRepository paymentRepo;
    private final RazorpayGateway razorpayGateway;
    private final LedgerService ledgerService;
    private final KafkaTemplate<String, String> kafka;

    /**
     * Initiates a refund through the payment gateway.
     */
    @Transactional
    public RefundRecord initiateRefund(UUID paymentId, UUID bookingId, long amountPaise,
                                       String reason, RefundType type) {
        // Try to find the payment record; for COD bookings there may be none
        Payment payment = paymentRepo.findById(paymentId)
                .or(() -> bookingId != null ? paymentRepo.findFirstByBookingIdOrderByCreatedAtDesc(bookingId) : java.util.Optional.empty())
                .orElse(null);

        boolean isCashRefund = (payment == null || payment.getRazorpayPaymentId() == null);

        RefundRecord refund = RefundRecord.builder()
                .paymentId(payment != null ? payment.getId() : paymentId)
                .bookingId(bookingId)
                .amountPaise(amountPaise)
                .reason(reason)
                .refundType(type)
                .status(RefundStatus.INITIATED)
                .build();
        refund = refundRecordRepo.save(refund);

        try {
            refund.setStatus(RefundStatus.PROCESSING);
            refundRecordRepo.save(refund);

            if (isCashRefund) {
                // COD/Cash booking — no Razorpay refund, record ledger entry only
                refund.setGatewayRefundId("CASH_REFUND");
                log.info("Cash refund recorded (no gateway) for booking {}: {} paise", bookingId, amountPaise);
            } else {
                // Online payment — refund via Razorpay
                String gatewayRefundId = razorpayGateway.refund(payment.getRazorpayPaymentId(), amountPaise);
                refund.setGatewayRefundId(gatewayRefundId);
            }

            refund.setStatus(RefundStatus.COMPLETED);
            refund.setCompletedAt(OffsetDateTime.now());
            refundRecordRepo.save(refund);

            ledgerService.recordEntry(
                    bookingId,
                    isCashRefund ? "CASH_REFUND" : "REFUND",
                    isCashRefund ? "cash_account" : "escrow_account",
                    "guest_receivable",
                    amountPaise,
                    "Refund: " + reason + " (" + type + ")" + (isCashRefund ? " [CASH]" : ""),
                    refund.getId()
            );

            kafka.send("payment.refunded", bookingId != null ? bookingId.toString() : paymentId.toString());
            log.info("Refund completed for {} {}: {} paise, reason={}",
                    isCashRefund ? "cash booking" : "payment", paymentId, amountPaise, reason);

        } catch (Exception e) {
            refund.setStatus(RefundStatus.FAILED);
            refund.setFailureReason(e.getMessage());
            refundRecordRepo.save(refund);
            log.error("Refund failed for {}: {}", paymentId, e.getMessage());
        }

        return refund;
    }

    /**
     * Refunds part of a captured Razorpay payment, checked against Razorpay itself.
     *
     * Unlike {@link #initiateRefund}, this never records a "cash" refund: if the payment
     * isn't a captured Razorpay payment for the expected order, or the amount is more than
     * what is still refundable on it, the refund FAILS. Idempotent per booking + type: an
     * existing COMPLETED / in-flight refund is returned instead of refunding twice.
     */
    @Transactional
    public RefundRecord refundCapturedPayment(UUID bookingId, String razorpayPaymentId, String expectedOrderId,
                                              long amountPaise, String reason, RefundType type) {
        return refundChecked(bookingId, razorpayPaymentId, expectedOrderId, p -> amountPaise, amountPaise, reason, type);
    }

    /**
     * Refunds everything Razorpay captured on this payment except {@code keepPaise} (a deposit in the
     * same payment that is refunded separately). Same checks as {@link #refundCapturedPayment}.
     */
    @Transactional
    public RefundRecord refundWholePayment(UUID bookingId, String razorpayPaymentId, String expectedOrderId,
                                           long keepPaise, String reason, RefundType type) {
        if (keepPaise < 0) throw new IllegalArgumentException("keepPaise can't be negative");
        return refundChecked(bookingId, razorpayPaymentId, expectedOrderId, p -> p.amountPaise() - keepPaise, 0, reason, type);
    }

    private RefundRecord refundChecked(UUID bookingId, String razorpayPaymentId, String expectedOrderId,
                                       java.util.function.ToLongFunction<RazorpayGateway.PaymentInfo> amount,
                                       long plannedPaise, String reason, RefundType type) {
        for (RefundRecord r : refundRecordRepo.findByBookingId(bookingId)) {
            if (r.getRefundType() == type && r.getStatus() != RefundStatus.FAILED) {
                log.info("Refund for booking {} ({}) already exists: {} {}", bookingId, type, r.getId(), r.getStatus());
                return r;
            }
        }
        Payment local = paymentRepo.findFirstByBookingIdOrderByCreatedAtDesc(bookingId).orElse(null);
        // refunds.payment_id is NOT NULL; fall back to a stable id derived from the Razorpay payment
        UUID localId = local != null ? local.getId()
                : UUID.nameUUIDFromBytes(("razorpay:" + razorpayPaymentId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return execute(bookingId, localId, razorpayPaymentId, expectedOrderId, amount, plannedPaise, reason, type);
    }

    public record StayRefund(String status, long amountPaise, String error) {}

    /**
     * Refunds a cancelled stay: {@code percent} of what was paid online, plus all of a security deposit
     * that was paid (the deposit counts as paid last, after the stay itself). A stay can have two
     * payments, so the newest is refunded first. A payment captured after {@code cancelledAt} goes back
     * in full. Safe to repeat: a payment is refunded at most once.
     */
    @Transactional
    public StayRefund refundStay(UUID bookingId, int percent, long totalPaise, long depositPaise,
                                 java.time.OffsetDateTime cancelledAt, String reason) {
        if (percent < 0 || percent > 100 || depositPaise < 0) throw new IllegalArgumentException("Invalid refund request");
        List<Payment> payments = paymentRepo.findByBookingIdAndStatusInAndRazorpayPaymentIdIsNotNullOrderByCreatedAtDesc(
                bookingId, List.of(PaymentStatus.CAPTURED, PaymentStatus.REFUNDED));
        java.util.function.Predicate<Payment> late = p -> cancelledAt != null && p.getCapturedAt() != null
                && p.getCapturedAt().isAfter(cancelledAt);
        long latePaid = payments.stream().filter(late).mapToLong(Payment::getAmountPaise).sum();
        long paid = payments.stream().filter(late.negate()).mapToLong(Payment::getAmountPaise).sum();
        long depositPaid = Math.max(0, Math.min(depositPaise, paid - Math.max(0, totalPaise - depositPaise)));
        long left = depositPaid + (paid - depositPaid) * percent / 100;
        if (left + latePaid <= 0) return new StayRefund("NOTHING_DUE", 0, null);

        List<RefundRecord> before = refundRecordRepo.findByBookingId(bookingId);
        long done = 0;
        String error = null;
        for (Payment p : payments) {
            long part = late.test(p) ? p.getAmountPaise() : Math.min(left, p.getAmountPaise());
            if (part <= 0) continue;
            if (!late.test(p)) left -= part;
            RefundRecord r = before.stream()
                    .filter(x -> x.getRefundType() == RefundType.STAY_CANCELLATION && p.getId().equals(x.getPaymentId())
                            && x.getStatus() != RefundStatus.FAILED)
                    .findFirst()
                    .orElseGet(() -> execute(bookingId, p.getId(), p.getRazorpayPaymentId(), p.getRazorpayOrderId(),
                            info -> part, part, reason, RefundType.STAY_CANCELLATION));
            if (r.getStatus() == RefundStatus.COMPLETED) done += r.getAmountPaise();
            else error = r.getFailureReason() == null ? "Refund is " + r.getStatus() : r.getFailureReason();
        }
        return error == null ? new StayRefund("PROCESSED", done, null) : new StayRefund("FAILED", done, error);
    }

    /** Checks the payment with Razorpay, refunds it and records the outcome. Callers rule out a repeat. */
    private RefundRecord execute(UUID bookingId, UUID localPaymentId, String razorpayPaymentId, String expectedOrderId,
                                 java.util.function.ToLongFunction<RazorpayGateway.PaymentInfo> amount,
                                 long plannedPaise, String reason, RefundType type) {
        String why = reason == null ? type.name() : reason.length() > 50 ? reason.substring(0, 50) : reason;
        RefundRecord refund = refundRecordRepo.save(RefundRecord.builder()
                .paymentId(localPaymentId)
                .bookingId(bookingId)
                .amountPaise(plannedPaise)
                .reason(why)
                .refundType(type)
                .status(RefundStatus.PROCESSING)
                .build());
        try {
            if (razorpayPaymentId == null || razorpayPaymentId.isBlank()) throw new IllegalStateException("No Razorpay payment on this booking");
            RazorpayGateway.PaymentInfo p = razorpayGateway.fetchPayment(razorpayPaymentId);
            long amountPaise = amount.applyAsLong(p);
            if (amountPaise <= 0) throw new IllegalStateException("Nothing to refund");
            refund.setAmountPaise(amountPaise);
            if (!"captured".equals(p.status()) && !"refunded".equals(p.status())) {
                throw new IllegalStateException("Payment is " + p.status() + ", not captured");
            }
            if (expectedOrderId != null && !expectedOrderId.isBlank() && !expectedOrderId.equals(p.orderId())) {
                throw new IllegalStateException("Payment belongs to a different order");
            }
            if (amountPaise > p.refundablePaise()) {
                throw new IllegalStateException("Refund " + amountPaise + " is more than the refundable " + p.refundablePaise());
            }
            String gatewayRefundId = razorpayGateway.refund(razorpayPaymentId, amountPaise);
            refund.setGatewayRefundId(gatewayRefundId);
            refund.setStatus(RefundStatus.COMPLETED);
            refund.setCompletedAt(OffsetDateTime.now());
            refundRecordRepo.save(refund);
            ledgerService.recordEntry(bookingId, "REFUND", "escrow_account", "guest_receivable", amountPaise,
                    "Refund: " + why + " (" + type + ")", refund.getId());
            log.info("Refund {} paise for booking {} via Razorpay {} ({})", amountPaise, bookingId, gatewayRefundId, type);
        } catch (Exception e) {
            refund.setStatus(RefundStatus.FAILED);
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            refund.setFailureReason(msg.length() > 500 ? msg.substring(0, 500) : msg);
            refundRecordRepo.save(refund);
            log.error("Refund failed for booking {} ({}): {}", bookingId, type, msg);
        }
        return refund;
    }

    /**
     * Convenience method accepting RefundRequest DTO.
     */
    @Transactional
    public RefundRecord initiateRefund(RefundRequest req) {
        return initiateRefund(
                req.paymentId(),
                req.bookingId(),
                req.amountPaise(),
                req.reason(),
                RefundType.valueOf(req.refundType())
        );
    }

    public List<RefundRecord> getRefunds(UUID bookingId) {
        return refundRecordRepo.findByBookingId(bookingId);
    }

    /**
     * Calculates refund amount based on cancellation policy and time before check-in.
     *
     * @param totalPaise total payment amount in paise
     * @param cancellationPolicy FREE, MODERATE, or STRICT
     * @param hoursBeforeCheckin hours remaining before check-in
     * @return refund amount in paise
     */
    public long calculateRefundAmount(long totalPaise, String cancellationPolicy, long hoursBeforeCheckin) {
        if (cancellationPolicy == null) {
            cancellationPolicy = "MODERATE";
        }

        return switch (cancellationPolicy.toUpperCase()) {
            case "FREE" -> {
                if (hoursBeforeCheckin > 48) {
                    yield totalPaise; // 100% refund
                } else {
                    yield totalPaise / 2; // 50% if within 48h even on free policy
                }
            }
            case "MODERATE" -> {
                if (hoursBeforeCheckin > 48) {
                    yield totalPaise; // 100%
                } else if (hoursBeforeCheckin >= 24) {
                    yield totalPaise / 2; // 50%
                } else {
                    yield 0L; // No refund
                }
            }
            case "STRICT" -> {
                if (hoursBeforeCheckin > 48) {
                    yield totalPaise / 2; // 50%
                } else {
                    // Only platform fee refunded (roughly 0% of booking)
                    yield 0L;
                }
            }
            default -> 0L;
        };
    }

    /**
     * Calculates medical tourism refund amounts.
     *
     * @param treatmentPaise treatment cost in paise
     * @param accommodationPaise accommodation cost in paise
     * @param daysBeforeProcedure days remaining before medical procedure
     * @return total refund amount in paise
     */
    public long calculateMedicalRefund(long treatmentPaise, long accommodationPaise, long daysBeforeProcedure) {
        long treatmentRefund;
        long accommodationRefund;

        if (daysBeforeProcedure > 7) {
            // >7 days: 80% treatment + 100% accommodation
            treatmentRefund = (treatmentPaise * 80) / 100;
            accommodationRefund = accommodationPaise;
        } else if (daysBeforeProcedure >= 3) {
            // 3-7 days: 50% treatment + 50% accommodation
            treatmentRefund = treatmentPaise / 2;
            accommodationRefund = accommodationPaise / 2;
        } else {
            // <3 days: 0% treatment + accommodation minus 1 night
            treatmentRefund = 0;
            long perNightEstimate = accommodationPaise > 0
                    ? accommodationPaise / Math.max(daysBeforeProcedure + 1, 1)
                    : 0;
            accommodationRefund = Math.max(0, accommodationPaise - perNightEstimate);
        }

        return treatmentRefund + accommodationRefund;
    }
}
