package com.safar.payment.service;

import com.safar.payment.dto.PaymentOrderResponse;
import com.safar.payment.entity.Payment;
import com.safar.payment.entity.Payout;
import com.safar.payment.entity.enums.PaymentStatus;
import com.safar.payment.entity.enums.PayoutStatus;
import com.safar.payment.repository.PaymentRepository;
import com.safar.payment.repository.PayoutItemRepository;
import com.safar.payment.repository.PayoutRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class BookingPaymentService {

    private final RazorpayGateway razorpayGateway;
    private final PaymentRepository paymentRepo;
    private final PayoutRepository payoutRepo;
    private final KafkaTemplate<String, String> kafka;
    private final LedgerService ledgerService;
    private final PayoutItemRepository payoutItemRepo;
    private final PaymentAmountGuard amountGuard;

    @Value("${razorpay.key-id}")
    private String razorpayKeyId;

    @Value("${razorpay.webhook-secret}")
    private String webhookSecret;

    @Transactional
    public PaymentOrderResponse createOrder(UUID bookingId, Long amountPaise) throws Exception {
        // If amountPaise not provided, look up from existing payment or fail
        if (amountPaise == null) {
            throw new IllegalArgumentException("amountPaise is required");
        }
        amountGuard.check(bookingId, amountPaise);

        String orderId = razorpayGateway.createOrder(amountPaise, bookingId.toString());

        Payment payment = Payment.builder()
                .bookingId(bookingId)
                .razorpayOrderId(orderId)
                .amountPaise(amountPaise)
                .status(PaymentStatus.CREATED)
                .build();
        paymentRepo.save(payment);

        return new PaymentOrderResponse(orderId, amountPaise, "INR", razorpayKeyId);
    }

    /**
     * Creates a Razorpay Payment Link for a booking's remaining balance.
     * The host can share the returned shortUrl with the guest (WhatsApp / SMS / email).
     * When the guest pays, Razorpay fires `payment_link.paid` → kafka payment.captured
     * → booking-service.markBalancePaid (zeroes dueAtPropertyPaise).
     */
    public RazorpayGateway.PaymentLinkResult createBalancePaymentLink(
            UUID bookingId, long amountPaise,
            String customerName, String customerPhone, String customerEmail) throws Exception {
        if (amountPaise <= 0) {
            throw new IllegalArgumentException("amountPaise must be positive");
        }
        amountGuard.check(bookingId, amountPaise);
        return razorpayGateway.createPaymentLink(
                amountPaise,
                "BhramanKaro booking balance",
                customerName, customerPhone, customerEmail,
                bookingId.toString()
        );
    }

    @Transactional
    public void verifyPayment(String razorpayOrderId, String razorpayPaymentId, String razorpaySignature) {
        if (!razorpayGateway.verifyPaymentSignature(razorpayOrderId, razorpayPaymentId, razorpaySignature)) {
            throw new SecurityException("Invalid payment signature");
        }

        Payment payment = paymentRepo.findByRazorpayOrderId(razorpayOrderId)
                .orElseThrow(() -> new IllegalArgumentException("Payment not found for order: " + razorpayOrderId));

        if (payment.getStatus() == PaymentStatus.CAPTURED) {
            return; // Already processed via webhook
        }

        payment.setRazorpayPaymentId(razorpayPaymentId);
        payment.setStatus(PaymentStatus.CAPTURED);
        payment.setCapturedAt(OffsetDateTime.now());
        paymentRepo.save(payment);

        kafka.send("payment.captured", payment.getBookingId().toString());
        log.info("Payment verified and captured for booking {}", payment.getBookingId());
    }

    /**
     * Event bookings (services-service) confirm a checkout before marking the advance or
     * balance paid. Checks with Razorpay that the payment exists, is captured (or
     * authorized), belongs to the order we created for this booking and covers the amount
     * due; then records the Razorpay payment id on our payment row (needed for refunds).
     * Idempotent: confirming the same payment again returns the recorded result.
     *
     * @throws IllegalArgumentException when the payment doesn't check out (caller → 400)
     */
    @Transactional
    public Payment confirmEventPayment(UUID bookingId, String razorpayOrderId, String razorpayPaymentId,
                                       long minAmountPaise) throws Exception {
        if (bookingId == null || isBlank(razorpayOrderId) || isBlank(razorpayPaymentId)) {
            throw new IllegalArgumentException("bookingId, razorpayOrderId and razorpayPaymentId are required");
        }
        Payment payment = paymentRepo.findByRazorpayOrderId(razorpayOrderId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown payment order"));
        if (!bookingId.equals(payment.getBookingId())) {
            throw new IllegalArgumentException("This payment order belongs to another booking");
        }
        if (payment.getRazorpayPaymentId() != null) {
            if (!payment.getRazorpayPaymentId().equals(razorpayPaymentId)) {
                throw new IllegalArgumentException("This order was already paid with a different payment");
            }
            // Already recorded (earlier confirm or the signed webhook). Razorpay charges exactly the
            // order amount, so the order amount must still cover what's due now.
            if (payment.getAmountPaise() == null || payment.getAmountPaise() < minAmountPaise) {
                throw new IllegalArgumentException("Payment is less than the amount due");
            }
            return payment;
        }
        RazorpayGateway.PaymentInfo info = razorpayGateway.fetchPayment(razorpayPaymentId);
        if (!razorpayOrderId.equals(info.orderId())) {
            throw new IllegalArgumentException("Payment doesn't belong to this order");
        }
        if (!"captured".equals(info.status()) && !"authorized".equals(info.status())) {
            throw new IllegalArgumentException("Payment is " + info.status() + ", not completed");
        }
        if (info.amountPaise() < minAmountPaise) {
            throw new IllegalArgumentException("Payment of " + info.amountPaise() + " paise is less than the "
                    + minAmountPaise + " paise due");
        }
        payment.setRazorpayPaymentId(razorpayPaymentId);
        if ("captured".equals(info.status())) {
            payment.setStatus(PaymentStatus.CAPTURED);
            if (payment.getCapturedAt() == null) payment.setCapturedAt(OffsetDateTime.now());
        } else {
            payment.setStatus(PaymentStatus.AUTHORIZED);
        }
        Payment saved = paymentRepo.save(payment);
        log.info("Event payment confirmed: booking={} order={} payment={} amount={} status={}",
                bookingId, razorpayOrderId, razorpayPaymentId, info.amountPaise(), info.status());
        return saved;
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }

    @Transactional
    public void handlePaymentWebhook(String payload, String signature) {
        if (!razorpayGateway.verifyWebhookSignature(payload, signature, webhookSecret)) {
            throw new SecurityException("Invalid webhook signature");
        }

        String eventType = extractField(payload, "event");

        // Handle payout events (RazorpayX)
        if (eventType.startsWith("payout.")) {
            handlePayoutWebhook(payload, eventType);
            return;
        }

        // Balance payment link paid by guest from a sharable link
        if ("payment_link.paid".equals(eventType)) {
            handlePaymentLinkPaid(payload);
            return;
        }

        String orderId = extractField(payload, "order_id");

        if ("payment.captured".equals(eventType)) {
            handlePaymentCapture(orderId, webhookPaymentId(payload));
        } else if ("payment.failed".equals(eventType)) {
            handlePaymentFailed(orderId);
        }
    }

    private void handlePaymentLinkPaid(String payload) {
        try {
            JSONObject entity = new JSONObject(payload)
                    .getJSONObject("payload")
                    .getJSONObject("payment_link")
                    .getJSONObject("entity");
            String bookingId = entity.optJSONObject("notes") != null
                    ? entity.getJSONObject("notes").optString("bookingId", null)
                    : null;
            if (bookingId == null || bookingId.isBlank()) {
                log.warn("payment_link.paid received without bookingId in notes — ignored");
                return;
            }
            recordLinkPayment(payload, UUID.fromString(bookingId));
            kafka.send("payment.captured", bookingId);
            log.info("payment_link.paid → fired payment.captured for booking {}", bookingId);
        } catch (Exception e) {
            log.error("Failed to process payment_link.paid webhook: {}", e.getMessage(), e);
        }
    }

    /** Links are paid on an order of their own; without this row the payment could never be refunded. */
    private void recordLinkPayment(String payload, UUID bookingId) {
        JSONObject p = new JSONObject(payload).getJSONObject("payload").optJSONObject("payment");
        JSONObject e = p == null ? null : p.optJSONObject("entity");
        String id = e == null ? "" : e.optString("id", "");
        String order = e == null ? "" : e.optString("order_id", "");
        long amount = e == null ? 0 : e.optLong("amount", 0);
        if (id.isBlank() || order.isBlank() || amount <= 0) {
            log.error("Payment link for booking {} was paid but its payment details are missing", bookingId);
            return;
        }
        if (paymentRepo.findByRazorpayOrderId(order).isPresent()) return;   // repeated webhook
        paymentRepo.save(Payment.builder().bookingId(bookingId).razorpayOrderId(order).razorpayPaymentId(id)
                .amountPaise(amount).status(PaymentStatus.CAPTURED).capturedAt(OffsetDateTime.now()).build());
    }

    /** payload.payment.entity.id of a payment.* webhook, or null. */
    static String webhookPaymentId(String payload) {
        try {
            JSONObject entity = new JSONObject(payload).getJSONObject("payload")
                    .getJSONObject("payment").getJSONObject("entity");
            String id = entity.optString("id", null);
            return id == null || id.isBlank() ? null : id;
        } catch (Exception e) {
            return null;
        }
    }

    private void handlePaymentCapture(String orderId, String razorpayPaymentId) {
        paymentRepo.findByRazorpayOrderId(orderId).ifPresent(payment -> {
            // Keep the Razorpay payment id: refunds need it (it was never stored before).
            if (razorpayPaymentId != null && payment.getRazorpayPaymentId() == null) {
                payment.setRazorpayPaymentId(razorpayPaymentId);
            }
            // Razorpay repeats webhooks: a refunded payment stays refunded, and the first time counts.
            if (payment.getStatus() != PaymentStatus.REFUNDED) payment.setStatus(PaymentStatus.CAPTURED);
            if (payment.getCapturedAt() == null) payment.setCapturedAt(OffsetDateTime.now());
            paymentRepo.save(payment);
            kafka.send("payment.captured", payment.getBookingId().toString());
            log.info("Payment captured for booking {}", payment.getBookingId());
        });
    }

    private void handlePayoutWebhook(String payload, String eventType) {
        try {
            JSONObject root = new JSONObject(payload);
            JSONObject payoutEntity = root.getJSONObject("payload")
                    .getJSONObject("payout")
                    .getJSONObject("entity");

            String razorpayPayoutId = payoutEntity.getString("id");
            String status = payoutEntity.optString("status", "");
            String utr = payoutEntity.optString("utr", null);

            payoutRepo.findByRazorpayPayoutId(razorpayPayoutId).ifPresentOrElse(payout -> {
                PayoutStatus cur = payout.getStatus();
                switch (eventType) {
                    case "payout.processed" -> {
                        if (cur != PayoutStatus.PROCESSING && cur != PayoutStatus.PENDING) {
                            log.info("Ignoring {} for payout {} in state {}", eventType, razorpayPayoutId, cur);
                            return;
                        }
                        payout.setStatus(PayoutStatus.COMPLETED);
                        payout.setCompletedAt(OffsetDateTime.now());
                        if (utr != null && !utr.isBlank()) payout.setUtr(utr.length() > 40 ? utr.substring(0, 40) : utr);
                        payoutRepo.save(payout);
                        postPayoutLedger(payout, false, "Host payout completed (UTR " + utr + ")");
                        kafka.send("payout.completed", payout.getHostId().toString());
                        log.info("Payout completed: {} (UTR: {}) for host {}", razorpayPayoutId, utr, payout.getHostId());
                    }
                    case "payout.reversed" -> {
                        if (cur != PayoutStatus.PROCESSING && cur != PayoutStatus.COMPLETED) {
                            log.info("Ignoring {} for payout {} in state {}", eventType, razorpayPayoutId, cur);
                            return;
                        }
                        // A COMPLETED payout that is reversed returns money to us: undo the bank_cash entry.
                        if (cur == PayoutStatus.COMPLETED) {
                            postPayoutLedger(payout, true, "Host payout reversed");
                        }
                        payout.setStatus(PayoutStatus.REVERSED);
                        payout.setFailureReason("Payout reversed by bank. Status: " + status);
                        payoutRepo.save(payout);
                        kafka.send("payout.reversed", payout.getHostId().toString());
                        log.warn("Payout reversed: {} for host {}", razorpayPayoutId, payout.getHostId());
                    }
                    case "payout.failed", "payout.rejected" -> {
                        if (cur != PayoutStatus.PROCESSING && cur != PayoutStatus.PENDING) {
                            log.info("Ignoring {} for payout {} in state {}", eventType, razorpayPayoutId, cur);
                            return;
                        }
                        String failureReason = payoutEntity.optString("failure_reason", "Unknown");
                        payout.setStatus(PayoutStatus.FAILED);
                        payout.setFailureReason(failureReason);
                        payout.setRetryCount(payout.getRetryCount() + 1);
                        payoutRepo.save(payout);
                        kafka.send("payout.failed", payout.getHostId().toString());
                        log.error("Payout failed: {} for host {} — {}", razorpayPayoutId, payout.getHostId(), failureReason);
                    }
                    default -> log.debug("Unhandled payout event: {}", eventType);
                }
            }, () -> log.warn("No payout found for Razorpay payout ID: {}", razorpayPayoutId));
        } catch (Exception e) {
            log.error("Failed to process payout webhook: {}", e.getMessage(), e);
        }
    }

    @Transactional
    public Payout retryPayout(UUID payoutId) {
        Payout payout = payoutRepo.findById(payoutId)
                .orElseThrow(() -> new RuntimeException("Payout not found: " + payoutId));

        if (payout.getStatus() != PayoutStatus.FAILED && payout.getStatus() != PayoutStatus.REVERSED) {
            throw new RuntimeException("Can only retry FAILED or REVERSED payouts. Current: " + payout.getStatus());
        }

        try {
            String razorpayPayoutId = razorpayGateway.createPayout(
                    payout.getUpiId(), payout.getNetAmountPaise(), "payout",
                    "retry-" + payout.getId().toString().substring(0, 8));
            payout.setRazorpayPayoutId(razorpayPayoutId);
            payout.setStatus(PayoutStatus.PROCESSING);
            payout.setFailureReason(null);
            payout.setInitiatedAt(OffsetDateTime.now());
            log.info("Payout retried: {} → {}", payoutId, razorpayPayoutId);
        } catch (Exception e) {
            payout.setFailureReason("Retry failed: " + e.getMessage());
            payout.setRetryCount(payout.getRetryCount() + 1);
            log.error("Payout retry failed for {}: {}", payoutId, e.getMessage());
        }

        return payoutRepo.save(payout);
    }

    private void handlePaymentFailed(String orderId) {
        paymentRepo.findByRazorpayOrderId(orderId).ifPresent(payment -> {
            if (payment.getStatus() == PaymentStatus.CAPTURED || payment.getStatus() == PaymentStatus.REFUNDED) {
                return;   // an earlier attempt failed, but the order was paid
            }
            payment.setStatus(PaymentStatus.FAILED);
            paymentRepo.save(payment);
            kafka.send("payment.failed", payment.getBookingId().toString());
            log.warn("Payment failed for booking {}", payment.getBookingId());
        });
    }

    @Transactional
    public Payout initiateHostPayout(UUID hostId, UUID bookingId, Long amountPaise, String upiId) {
        Payout payout = Payout.builder()
                .hostId(hostId)
                .bookingId(bookingId)
                .amountPaise(amountPaise)
                .netAmountPaise(amountPaise)
                .method("UPI")
                .upiId(upiId)
                .status(PayoutStatus.PENDING)
                .initiatedAt(OffsetDateTime.now())
                .build();
        Payout saved = payoutRepo.save(payout);

        // Attempt Razorpay payout
        try {
            String razorpayPayoutId = razorpayGateway.createPayout(
                    upiId, amountPaise, "payout",
                    "booking-" + bookingId.toString().substring(0, 8));
            saved.setRazorpayPayoutId(razorpayPayoutId);
            saved.setStatus(PayoutStatus.PROCESSING);
            payoutRepo.save(saved);
            log.info("Payout initiated for host {} booking {}: {}", hostId, bookingId, razorpayPayoutId);
        } catch (Exception e) {
            saved.setFailureReason(e.getMessage());
            saved.setStatus(PayoutStatus.FAILED);
            saved.setRetryCount(saved.getRetryCount() + 1);
            payoutRepo.save(saved);
            log.error("Payout failed for host {} booking {}: {}", hostId, bookingId, e.getMessage());
        }

        return saved;
    }

    @Transactional
    public Payout initiateSettlementPayout(UUID hostId, UUID tenancyId, Long amountPaise, String upiId) {
        Payout payout = Payout.builder()
                .hostId(hostId)
                .amountPaise(amountPaise)
                .netAmountPaise(amountPaise)
                .method("UPI")
                .upiId(upiId)
                .status(PayoutStatus.PENDING)
                .initiatedAt(OffsetDateTime.now())
                .build();
        Payout saved = payoutRepo.save(payout);

        try {
            String razorpayPayoutId = razorpayGateway.createPayout(
                    upiId, amountPaise, "refund",
                    "settlement-" + tenancyId.toString().substring(0, 8));
            saved.setRazorpayPayoutId(razorpayPayoutId);
            saved.setStatus(PayoutStatus.PROCESSING);
            payoutRepo.save(saved);
            log.info("Settlement payout initiated for tenancy {}: {}", tenancyId, razorpayPayoutId);
        } catch (Exception e) {
            saved.setFailureReason(e.getMessage());
            saved.setStatus(PayoutStatus.FAILED);
            saved.setRetryCount(saved.getRetryCount() + 1);
            payoutRepo.save(saved);
            log.error("Settlement payout failed for tenancy {}: {}", tenancyId, e.getMessage());
        }

        return saved;
    }

    /** One ledger entry per booking paid by this payout (batched payouts span many bookings). */
    private void postPayoutLedger(Payout payout, boolean reverse, String description) {
        var items = payoutItemRepo.findByPayoutId(payout.getId());
        if (items.isEmpty() && payout.getBookingId() != null) {
            items = java.util.List.of(com.safar.payment.entity.PayoutItem.builder()
                    .bookingId(payout.getBookingId()).amountPaise(payout.getNetAmountPaise()).build());
        }
        for (var it : items) {
            if (it.getBookingId() == null) continue;
            ledgerService.recordEntry(it.getBookingId(), reverse ? "PAYOUT_REVERSAL" : "PAYOUT",
                    reverse ? "bank_cash" : "host_payable", reverse ? "host_payable" : "bank_cash",
                    it.getAmountPaise(), description, payout.getId());
        }
    }

    private String extractField(String json, String field) {
        try {
            JSONObject root = new JSONObject(json);
            if ("event".equals(field)) {
                return root.optString("event", "");
            }
            if ("order_id".equals(field)) {
                return root.getJSONObject("payload")
                        .getJSONObject("payment")
                        .getJSONObject("entity")
                        .optString("order_id", "");
            }
            return root.optString(field, "");
        } catch (Exception e) {
            log.warn("Failed to extract '{}' from webhook payload: {}", field, e.getMessage());
            return "";
        }
    }
}
