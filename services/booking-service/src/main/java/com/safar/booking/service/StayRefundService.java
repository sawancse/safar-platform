package com.safar.booking.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.booking.entity.Booking;
import com.safar.booking.entity.BookingRefund;
import com.safar.booking.repository.BookingRefundRepository;
import com.safar.booking.repository.BookingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Asks payment-service to refund a cancelled stay and keeps track of the answer. This service only
 * decides the percentage ({@link StayCancellation}); payment-service knows what was really paid.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StayRefundService {

    static final String REQUESTED = "REQUESTED";
    static final String PROCESSED = "PROCESSED";
    static final String NOTHING_DUE = "NOTHING_DUE";
    static final String FAILED = "FAILED";
    static final int MAX_ATTEMPTS = 3;
    /** Rule of a refund that only covers money paid after the booking was cancelled. */
    static final String PAID_AFTER_CANCEL = "Paid after the booking was cancelled";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final BookingRefundRepository refundRepo;
    private final BookingRepository bookingRepo;
    private final KafkaTemplate<String, String> kafka;

    /** Called in the cancelling transaction; the refund is only asked for once that has committed. */
    void onCancelled(Booking b, StayCancellation.Refund refund) {
        if (refund.percent() == null || refundRepo.findByBookingId(b.getId()).isPresent()) return;
        BookingRefund r = new BookingRefund();
        r.setBookingId(b.getId());
        r.setRefundPercent(refund.percent());
        r.setRule(refund.rule());
        r.setStatus(REQUESTED);
        r.setAttempts(1);
        r.setRequestedAt(OffsetDateTime.now());
        send(refundRepo.save(r), b);
        log.info("Stay {} cancelled: refund {}% ({})", b.getBookingRef(), refund.percent(), refund.rule());
    }

    /**
     * A checkout left open was paid after the booking was cancelled or had expired: that payment goes
     * back in full (payment-service compares the times). Sent by the next {@link #sweep}, when the
     * payment is surely recorded. Safe for repeated events: no payment is refunded twice.
     */
    @Transactional
    public void onPaidAfterCancel(Booking b) {
        BookingRefund r = refundRepo.findByBookingId(b.getId()).orElseGet(() -> {
            BookingRefund n = new BookingRefund();
            n.setBookingId(b.getId());
            n.setRefundPercent(0);
            n.setRule(PAID_AFTER_CANCEL);
            return n;
        });
        r.setStatus(REQUESTED);
        r.setAttempts(0);
        r.setRequestedAt(OffsetDateTime.now());
        refundRepo.save(r);
        log.warn("Payment event for cancelled stay {}: checking for money to give back", b.getBookingRef());
    }

    /** Admin: refunds of cancelled stays, newest first. */
    public List<Map<String, Object>> adminList() {
        List<BookingRefund> rows = refundRepo.findTop200ByOrderByRequestedAtDesc();
        Map<UUID, String> refs = new java.util.HashMap<>();
        bookingRepo.findAllById(rows.stream().map(BookingRefund::getBookingId).toList())
                .forEach(b -> refs.put(b.getId(), b.getBookingRef()));
        return rows.stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("bookingId", r.getBookingId());
            m.put("bookingRef", refs.getOrDefault(r.getBookingId(), ""));
            m.put("what", PAID_AFTER_CANCEL.equals(r.getRule()) ? r.getRule() : r.getRefundPercent() + "% · " + r.getRule());
            m.put("refundedPaise", r.getRefundedPaise());
            m.put("status", r.getStatus());
            m.put("attempts", r.getAttempts());
            m.put("requestedAt", r.getRequestedAt());
            m.put("error", r.getError());
            return m;
        }).toList();
    }

    /** Resends refunds that failed or got no answer, a few times. */
    @Scheduled(fixedDelayString = "${booking.refund.check-ms:1800000}", initialDelay = 270000)
    @Transactional
    public void sweep() {
        OffsetDateTime cutoff = OffsetDateTime.now().minusMinutes(30);
        for (BookingRefund r : refundRepo.findByStatusIn(List.of(REQUESTED, FAILED))) {
            if (r.getAttempts() < MAX_ATTEMPTS && r.getRequestedAt().isBefore(cutoff)) resend(r);
        }
    }

    /** Admin: try a failed or unanswered refund again now. */
    @Transactional
    public BookingRefund adminRetry(UUID bookingId) {
        BookingRefund r = refundRepo.findByBookingId(bookingId)
                .filter(x -> REQUESTED.equals(x.getStatus()) || FAILED.equals(x.getStatus()))
                .orElseThrow(() -> new IllegalStateException("There's no refund to retry on this booking"));
        resend(r);
        return r;
    }

    private void resend(BookingRefund r) {
        Booking b = bookingRepo.findById(r.getBookingId()).orElse(null);
        if (b == null) return;
        r.setStatus(REQUESTED);
        r.setAttempts(r.getAttempts() + 1);
        r.setRequestedAt(OffsetDateTime.now());
        send(refundRepo.save(r), b);
    }

    private void send(BookingRefund r, Booking b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bookingId", b.getId().toString());
        m.put("bookingRef", b.getBookingRef());
        m.put("percent", r.getRefundPercent());
        m.put("totalPaise", b.getTotalAmountPaise() == null ? 0 : b.getTotalAmountPaise());
        m.put("depositPaise", b.getSecurityDepositPaise() == null || PAID_AFTER_CANCEL.equals(r.getRule()) ? 0 : b.getSecurityDepositPaise());
        if (b.getCancelledAt() != null) m.put("cancelledAt", b.getCancelledAt().toString());
        publishAfterCommit("booking.refund.requested", b.getId(), m);
    }

    @KafkaListener(topics = "booking.refund.result", groupId = "booking-refund-result")
    @Transactional
    public void onRefundResult(String message) {
        JsonNode n;
        UUID id;
        try {
            n = JSON.readTree(message);
            id = UUID.fromString(n.path("bookingId").asText());
        } catch (Exception e) { return; }
        String status = n.path("status").asText("");
        if (!List.of(PROCESSED, NOTHING_DUE, FAILED).contains(status)) return;
        BookingRefund r = refundRepo.findByBookingId(id).orElse(null);
        if (r == null || PROCESSED.equals(r.getStatus()) || NOTHING_DUE.equals(r.getStatus())) return;   // repeated answer
        if (r.getAttempts() == 0) return;   // answer to an older request; a new one is about to be sent
        long before = r.getRefundedPaise() == null ? 0 : r.getRefundedPaise();
        r.setStatus(status);
        if (!FAILED.equals(status)) r.setRefundedPaise(n.path("amountPaise").asLong(0));
        if (FAILED.equals(status)) {
            String err = n.path("error").asText("Refund failed");
            r.setError(err.length() > 500 ? err.substring(0, 500) : err);
            log.error("Refund for stay {} FAILED (attempt {}): {}", id, r.getAttempts(), r.getError());
            alertTeam(r);
        } else {
            r.setProcessedAt(OffsetDateTime.now());
            r.setError(null);
            log.info("Refund for stay {}: {} {} paise", id, status, r.getRefundedPaise());
        }
        refundRepo.save(r);
        long added = (r.getRefundedPaise() == null ? 0 : r.getRefundedPaise()) - before;
        if (!PROCESSED.equals(status) || added <= 0) return;
        bookingRepo.findById(id).ifPresent(b -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("bookingId", id.toString());
            m.put("bookingRef", b.getBookingRef());
            m.put("guestId", b.getGuestId().toString());
            m.put("amountPaise", added);
            publishAfterCommit("booking.refund.completed", id, m);
        });
    }

    /** Our team gets an email for the first failure and for the last one, not for the tries in between. */
    private void alertTeam(BookingRefund r) {
        boolean willRetry = r.getAttempts() < MAX_ATTEMPTS;
        if (willRetry && r.getAttempts() > 1) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bookingId", r.getBookingId().toString());
        m.put("bookingRef", bookingRepo.findById(r.getBookingId()).map(Booking::getBookingRef).orElse(""));
        m.put("what", "Refund of a cancelled stay");
        m.put("tries", r.getAttempts());
        m.put("willRetry", willRetry);
        m.put("error", r.getError());
        m.put("page", "refunds");
        publishAfterCommit("refund.failed", r.getBookingId(), m);
    }

    private void publishAfterCommit(String topic, UUID bookingId, Map<String, Object> body) {
        String json;
        try { json = JSON.writeValueAsString(body); } catch (Exception e) { throw new IllegalStateException(e); }
        Runnable send = () -> {
            try { kafka.send(topic, bookingId.toString(), json); }
            catch (Exception e) { log.warn("{} for booking {} not sent: {}", topic, bookingId, e.getMessage()); }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) { send.run(); return; }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { send.run(); }
        });
    }
}
