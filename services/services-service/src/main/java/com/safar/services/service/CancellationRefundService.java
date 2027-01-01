package com.safar.services.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.CancellationRefund;
import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.ChefBookingStatus;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.repository.CancellationRefundRepository;
import com.safar.services.repository.ChefBookingRepository;
import com.safar.services.repository.EventBookingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Gives a customer's money back when a service booking is cancelled, by the rules the website shows:
 * <ul>
 *   <li>Cancelled by the partner or BhramanKaro, or never accepted: everything back.</li>
 *   <li>Cancelled by the customer before the partner accepted, or within 12 hours of booking
 *       (6 for cakes) and before the service time: everything back.</li>
 *   <li>Cancelled by the customer later: the advance is kept, a balance already paid goes back.</li>
 *   <li>Cancelled by the customer after the job started: nothing automatic, an admin decides.</li>
 * </ul>
 * Cook bookings use the same refunds with their own rule, see {@link #onCookCancelled}.
 * payment-service refunds what Razorpay really captured and never the same payment twice.
 * An appliance deposit is part of the advance payment but is returned by {@link DepositService}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CancellationRefundService {

    public enum By { CUSTOMER, PARTNER_OR_PLATFORM }

    static final String ADVANCE = "CANCEL_ADVANCE";
    static final String BALANCE = "CANCEL_BALANCE";
    static final String REQUESTED = "REQUESTED";
    static final String PROCESSED = "PROCESSED";
    static final String FAILED = "FAILED";
    static final int MAX_ATTEMPTS = 3;
    static final Duration FREE_WINDOW = Duration.ofHours(12);
    static final Duration CAKE_FREE_WINDOW = Duration.ofHours(6);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final CancellationRefundRepository refundRepo;
    private final EventBookingRepository eventRepo;
    private final ChefBookingRepository chefRepo;
    private final KafkaTemplate<String, String> kafka;
    private final EventBookingService eventBookingService;

    record Decision(boolean advance, boolean balance) {}

    /** Which payments go back. {@code before} is the booking's status before it was cancelled. */
    static Decision decide(EventBooking b, EventBookingStatus before, By by, OffsetDateTime now) {
        if (by == By.PARTNER_OR_PLATFORM) return new Decision(true, true);
        if (before == EventBookingStatus.INQUIRY || before == EventBookingStatus.QUOTED) return new Decision(true, true);
        if (before == EventBookingStatus.IN_PROGRESS || b.getJobStartedAt() != null) return new Decision(false, false);
        if (b.getEventDate() != null && !now.isBefore(
                b.getEventDate().atTime(BookingTime.parse(b.getEventTime())).atZone(IST).toOffsetDateTime())) {
            return new Decision(false, false);   // the service time has come: a no-show or a dispute, not a cancellation
        }
        Duration window = "DESIGNER_CAKE".equals(EventBookingService.menuType(b.getMenuDescription()))
                ? CAKE_FREE_WINDOW : FREE_WINDOW;
        boolean free = b.getCreatedAt() != null && !now.isAfter(b.getCreatedAt().plus(window));
        return new Decision(free, true);
    }

    /** Called in the cancelling transaction; the refund is only asked for once that has committed. */
    void onCancelled(EventBooking b, EventBookingStatus before, By by) {
        Decision d = decide(b, before, by, OffsetDateTime.now());
        if (d.advance()) queue(b, ADVANCE, b.getAdvanceRazorpayPaymentId(), b.getAdvanceRazorpayOrderId(), DepositService.depositOf(b));
        if (d.balance()) queue(b, BALANCE, b.getBalanceRazorpayPaymentId(), b.getBalanceRazorpayOrderId(), 0);
        boolean paid = notBlank(b.getAdvanceRazorpayPaymentId()) || notBlank(b.getBalanceRazorpayPaymentId());
        if (paid) log.info("Cancelled {} by {}: refund advance={} balance={}", b.getBookingRef(), by, d.advance(), d.balance());
    }

    /**
     * A cook booking was cancelled: what was paid online goes back, the advance always and the balance
     * unless {@code keepBalance}. Called in the cancelling transaction.
     */
    void onCookCancelled(ChefBooking b, boolean keepBalance) {
        queue(b.getId(), b.getBookingRef(), ADVANCE, b.getRazorpayPaymentId(), b.getRazorpayOrderId(), 0);
        if (!keepBalance) queue(b.getId(), b.getBookingRef(), BALANCE, b.getBalanceRazorpayPaymentId(), b.getBalanceRazorpayOrderId(), 0);
    }

    /** Money that reached us for a booking that was already cancelled: all of it goes back. */
    @Transactional
    public void onPaidAfterCancel(UUID bookingId, PaymentClient.Captured c) {
        EventBooking b = eventRepo.findById(bookingId).orElse(null);
        if (b == null || b.getStatus() != EventBookingStatus.CANCELLED
                || c.razorpayPaymentId().equals(b.getAdvanceRazorpayPaymentId())
                || c.razorpayPaymentId().equals(b.getBalanceRazorpayPaymentId())) return;
        if (!notBlank(b.getAdvanceRazorpayPaymentId())) {
            b.setAdvanceRazorpayOrderId(c.razorpayOrderId());
            b.setAdvanceRazorpayPaymentId(c.razorpayPaymentId());
            queue(b, ADVANCE, c.razorpayPaymentId(), c.razorpayOrderId(), 0);
        } else if (!notBlank(b.getBalanceRazorpayPaymentId())) {
            b.setBalanceRazorpayOrderId(c.razorpayOrderId());
            b.setBalanceRazorpayPaymentId(c.razorpayPaymentId());
            queue(b, BALANCE, c.razorpayPaymentId(), c.razorpayOrderId(), 0);
        } else {
            log.error("Third payment {} on cancelled booking {}: refund it in Razorpay", c.razorpayPaymentId(), b.getBookingRef());
            return;
        }
        eventRepo.save(b);
        log.warn("Booking {} was paid after it was cancelled: refunding {}", b.getBookingRef(), c.razorpayPaymentId());
    }

    /** The same for a cook booking, for example when the 2-hour limit cancelled it during the payment. */
    @Transactional
    public void onCookPaidAfterCancel(UUID bookingId, PaymentClient.Captured c) {
        ChefBooking b = chefRepo.findById(bookingId).orElse(null);
        if (b == null || b.getStatus() != ChefBookingStatus.CANCELLED
                || c.razorpayPaymentId().equals(b.getRazorpayPaymentId())
                || c.razorpayPaymentId().equals(b.getBalanceRazorpayPaymentId())) return;
        if (!notBlank(b.getRazorpayPaymentId())) {
            b.setRazorpayOrderId(c.razorpayOrderId());
            b.setRazorpayPaymentId(c.razorpayPaymentId());
            queue(b.getId(), b.getBookingRef(), ADVANCE, c.razorpayPaymentId(), c.razorpayOrderId(), 0);
        } else if (!notBlank(b.getBalanceRazorpayPaymentId())) {
            b.setBalanceRazorpayOrderId(c.razorpayOrderId());
            b.setBalanceRazorpayPaymentId(c.razorpayPaymentId());
            queue(b.getId(), b.getBookingRef(), BALANCE, c.razorpayPaymentId(), c.razorpayOrderId(), 0);
        } else {
            log.error("Third payment {} on cancelled cook booking {}: refund it in Razorpay", c.razorpayPaymentId(), b.getBookingRef());
            return;
        }
        b.setPaymentStatus("REFUND_INITIATED");
        chefRepo.save(b);
        log.warn("Cook booking {} was paid after it was cancelled: refunding {}", b.getBookingRef(), c.razorpayPaymentId());
    }

    /** Admin: refunds of cancelled bookings, newest first. */
    public List<Map<String, Object>> adminList() {
        List<CancellationRefund> rows = refundRepo.findTop200ByOrderByRequestedAtDesc();
        Map<UUID, String> refs = new java.util.HashMap<>();
        eventRepo.findAllById(rows.stream().map(CancellationRefund::getBookingId).toList())
                .forEach(e -> refs.put(e.getId(), e.getBookingRef()));
        chefRepo.findAllById(rows.stream().map(CancellationRefund::getBookingId).filter(id -> !refs.containsKey(id)).toList())
                .forEach(b -> refs.put(b.getId(), b.getBookingRef()));
        return rows.stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("bookingId", r.getBookingId());
            m.put("bookingRef", refs.getOrDefault(r.getBookingId(), ""));
            m.put("what", ADVANCE.equals(r.getKind()) ? "Advance" : "Balance");
            m.put("refundedPaise", r.getRefundedPaise());
            m.put("status", r.getStatus());
            m.put("attempts", r.getAttempts());
            m.put("requestedAt", r.getRequestedAt());
            m.put("error", r.getError());
            return m;
        }).toList();
    }

    private void queue(EventBooking b, String kind, String paymentId, String orderId, long keepPaise) {
        queue(b.getId(), b.getBookingRef(), kind, paymentId, orderId, keepPaise);
    }

    private void queue(UUID bookingId, String bookingRef, String kind, String paymentId, String orderId, long keepPaise) {
        if (!notBlank(paymentId) || refundRepo.findByBookingIdAndKind(bookingId, kind).isPresent()) return;
        CancellationRefund r = new CancellationRefund();
        r.setBookingId(bookingId);
        r.setKind(kind);
        r.setRazorpayPaymentId(paymentId);
        r.setRazorpayOrderId(orderId);
        r.setKeepPaise(keepPaise);
        r.setStatus(REQUESTED);
        r.setAttempts(1);
        r.setRequestedAt(OffsetDateTime.now());
        sendAfterCommit(refundRepo.save(r), bookingRef);
    }

    /** Resends refunds that failed or got no answer, a few times. */
    @Scheduled(fixedDelayString = "${services.cancel-refund.check-ms:1800000}", initialDelay = 270000)
    @Transactional
    public void sweep() {
        OffsetDateTime cutoff = OffsetDateTime.now().minusMinutes(30);
        for (CancellationRefund r : refundRepo.findByStatusIn(List.of(REQUESTED, FAILED))) {
            if (r.getAttempts() < MAX_ATTEMPTS && r.getRequestedAt().isBefore(cutoff)) resend(r);
        }
    }

    /** Admin: try the failed or unanswered refunds of this booking again now. */
    @Transactional
    public List<CancellationRefund> adminRetry(UUID bookingId) {
        List<CancellationRefund> open = refundRepo.findByBookingId(bookingId).stream()
                .filter(r -> !PROCESSED.equals(r.getStatus())).toList();
        if (open.isEmpty()) throw new IllegalStateException("There's no cancellation refund to retry on this booking");
        open.forEach(this::resend);
        return open;
    }

    private void resend(CancellationRefund r) {
        r.setStatus(REQUESTED);
        r.setAttempts(r.getAttempts() + 1);
        r.setRequestedAt(OffsetDateTime.now());
        sendAfterCommit(refundRepo.save(r), bookingRef(r.getBookingId()));
    }

    private String bookingRef(UUID id) {
        return eventRepo.findById(id).map(EventBooking::getBookingRef)
                .or(() -> chefRepo.findById(id).map(ChefBooking::getBookingRef)).orElse("");
    }

    private void sendAfterCommit(CancellationRefund r, String bookingRef) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bookingId", r.getBookingId().toString());
        m.put("bookingRef", bookingRef);
        m.put("razorpayPaymentId", r.getRazorpayPaymentId());
        m.put("razorpayOrderId", r.getRazorpayOrderId());
        m.put("keepPaise", r.getKeepPaise());
        m.put("reason", "Booking cancelled " + bookingRef);
        m.put("type", r.getKind());
        String json;
        try { json = JSON.writeValueAsString(m); } catch (Exception e) { throw new IllegalStateException(e); }
        Runnable send = () -> {
            try {
                kafka.send("event.booking.refund.requested", r.getBookingId().toString(), json);
            } catch (Exception e) {
                log.warn("{} request for {} not sent ({}); the sweep will resend it", r.getKind(), bookingRef, e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { send.run(); }
            });
        } else {
            send.run();
        }
    }

    @KafkaListener(topics = "event.booking.refund.result", groupId = "services-cancel-refund-result")
    @Transactional
    public void onRefundResult(String message) {
        JsonNode n;
        UUID id;
        try {
            n = JSON.readTree(message);
            id = UUID.fromString(n.path("bookingId").asText());
        } catch (Exception e) { return; }
        String kind = n.path("type").asText("");
        String status = n.path("status").asText("");
        if (!ADVANCE.equals(kind) && !BALANCE.equals(kind)) return;
        if (!PROCESSED.equals(status) && !FAILED.equals(status)) return;   // still in flight
        CancellationRefund r = refundRepo.findByBookingIdAndKind(id, kind).orElse(null);
        if (r == null || PROCESSED.equals(r.getStatus())) return;   // a repeated answer must not notify twice
        r.setStatus(status);
        if (PROCESSED.equals(status)) {
            r.setRefundedPaise(n.path("amountPaise").asLong(0));
            r.setProcessedAt(OffsetDateTime.now());
            r.setError(null);
        } else {
            String err = n.path("error").asText("Refund failed");
            r.setError(err.length() > 500 ? err.substring(0, 500) : err);
        }
        refundRepo.save(r);
        if (FAILED.equals(status)) {
            log.error("{} refund for booking {} FAILED (attempt {}): {}", kind, id, r.getAttempts(), r.getError());
            RefundAlert.send(kafka, id, bookingRef(id),
                    (ADVANCE.equals(kind) ? "Advance" : "Balance") + " refund of a cancelled booking",
                    n.path("amountPaise").asLong(0), r.getAttempts(), MAX_ATTEMPTS, r.getError(), "refunds");
            return;
        }
        log.info("{} refund for booking {} done: {} paise", kind, id, r.getRefundedPaise());
        eventRepo.findById(id).ifPresent(b -> eventBookingService.publishRefunded(b, r.getRefundedPaise()));
        chefRepo.findById(id).ifPresent(b -> {   // the customer was told the amount when it was cancelled
            List<CancellationRefund> all = refundRepo.findByBookingId(id);
            boolean balanceHeld = notBlank(b.getBalanceRazorpayPaymentId())
                    && all.stream().noneMatch(x -> BALANCE.equals(x.getKind()));
            if (!balanceHeld && all.stream().allMatch(x -> PROCESSED.equals(x.getStatus()))) {
                b.setPaymentStatus("REFUNDED");
                chefRepo.save(b);
            }
        });
    }

    private static boolean notBlank(String s) { return s != null && !s.isBlank(); }
}
