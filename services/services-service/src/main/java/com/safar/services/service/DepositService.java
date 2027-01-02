package com.safar.services.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.ServiceItem;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * Refundable security deposit on appliance rentals.
 *
 * <ul>
 *   <li>Vendor sets a deposit per item; at booking deposit = Σ item deposit × qty. It is charged
 *       with the advance ({@code advanceAmountPaise} includes it; {@code totalAmountPaise} doesn't),
 *       so the platform holds it.</li>
 *   <li>After the rental the vendor confirms the items came back, or reports damage with photos
 *       ({@link RentalCheckService}). The customer agrees or an admin decides what the vendor keeps;
 *       that is added to their payout and the rest is refunded automatically to the original
 *       payment (payment-service, Kafka).</li>
 *   <li>No answer within {@code services.deposit.auto-refund-days} after the rental ends → full refund.
 *       Cancelled after paying → full refund.</li>
 *   <li>Admin can give back part of what the vendor kept (a second refund) and retry failed refunds.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DepositService {

    public static final String UNPAID = "UNPAID";
    public static final String HELD = "HELD";
    /** The vendor reported damage; nothing is refunded or kept until that is settled. */
    public static final String CLAIMED = "CLAIMED";
    public static final String REFUND_REQUESTED = "REFUND_REQUESTED";
    public static final String REFUNDED = "REFUNDED";
    public static final String REFUND_FAILED = "REFUND_FAILED";
    public static final String KEPT = "KEPT";
    public static final String VOID = "VOID";

    static final String TYPE_REFUND = "DEPOSIT_REFUND";
    static final String TYPE_ADJUST = "DEPOSIT_ADJUSTMENT";
    static final int MAX_AUTO_ATTEMPTS = 3;
    /** Start of the note when nobody confirmed the return; such a rental is not closed by itself. */
    static final String AUTO_REFUND_NOTE = "Refunded automatically";
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final EventBookingRepository eventRepo;
    private final EventBookingVendorRepository assignmentRepo;
    private final KafkaTemplate<String, String> kafka;
    private final EventBookingService eventBookingService;

    @Value("${services.deposit.auto-refund-days:3}")
    private int autoRefundDays = 3;

    // ── Pricing ────────────────────────────────────────────────────────────

    public record Line(UUID itemId, String label, int qty, long unitPaise, long linePaise) {}

    public record Deposit(long totalPaise, List<Line> lines) {
        public static final Deposit NONE = new Deposit(0, List.of());
    }

    /** Σ item deposit × qty over the requested items (items without a deposit are skipped). */
    public static Deposit compute(Map<UUID, Integer> requested, Map<UUID, ServiceItem> items) {
        if (requested == null || items == null) return Deposit.NONE;
        long total = 0;
        List<Line> lines = new ArrayList<>();
        for (var e : requested.entrySet()) {
            ServiceItem it = items.get(e.getKey());
            int qty = e.getValue() == null ? 0 : e.getValue();
            if (it == null || qty < 1 || it.getDepositPaise() == null || it.getDepositPaise() <= 0) continue;
            long line = Math.multiplyExact(it.getDepositPaise(), (long) qty);
            total = Math.addExact(total, line);
            lines.add(new Line(it.getId(), it.getTitle(), qty, it.getDepositPaise(), line));
        }
        return total == 0 ? Deposit.NONE : new Deposit(total, lines);
    }

    public static long depositOf(EventBooking b) {
        return b.getDepositPaise() == null ? 0 : b.getDepositPaise();
    }

    // ── Lifecycle hooks (called by EventBookingService) ────────────────────

    /** The advance (which includes the deposit) was paid: the platform now holds it. */
    void onAdvancePaid(EventBooking b) {
        if (depositOf(b) > 0 && UNPAID.equals(b.getDepositStatus())) b.setDepositStatus(HELD);
    }

    /** Booking cancelled: an unpaid deposit is void; a held one goes back in full. */
    void onCancelled(EventBooking b) {
        if (depositOf(b) <= 0) return;
        if (UNPAID.equals(b.getDepositStatus())) {
            b.setDepositStatus(VOID);
            eventRepo.save(b);
        } else if (HELD.equals(b.getDepositStatus())) {
            settle(b, 0, null, null, "Refunded in full: booking cancelled");
        }
    }

    // ── Return and damage (rules in RentalCheckService) ────────────────────

    /** Everything came back fine: the full deposit goes back to the customer. */
    EventBooking returnedFine(EventBooking b) {
        return settle(b, 0, null, null, null);
    }

    /** The vendor reported damage: the money waits for the customer's answer or an admin. */
    void holdForClaim(EventBooking b) {
        if (eventRepo.moveDeposit(b.getId(), HELD, CLAIMED) == 0) throw new IllegalStateException("The deposit was already settled");
        b.setDepositStatus(CLAIMED);
    }

    /** The claim is agreed or decided: {@code keep} goes to the vendor, the rest back to the customer. */
    EventBooking settleClaim(EventBooking b, long keep, String reason) {
        return settle(b, keep, keep > 0 ? reason : null, null, keep > 0 ? null : "Refunded in full after a damage claim");
    }

    /**
     * Fixes the deposit outcome: records what is kept (added to the vendor's payout) and asks
     * payment-service to refund the rest.
     */
    private EventBooking settle(EventBooking b, long keep, String reason, String photo, String autoNote) {
        long deposit = depositOf(b);
        long refund = deposit - keep;
        if (eventRepo.moveDeposit(b.getId(), b.getDepositStatus(), refund > 0 ? REFUND_REQUESTED : KEPT) == 0) {
            throw new IllegalStateException("The deposit was already settled");
        }
        b.setDepositKeptPaise(keep);
        b.setDepositKeptReason(reason != null ? reason : autoNote);
        b.setDepositPhotoUrl(photo);
        b.setDepositReturnedAt(OffsetDateTime.now());
        b.setDepositRefundPaise(refund);
        if (keep > 0) addToPayout(b, keep);
        if (refund > 0) {
            b.setDepositStatus(REFUND_REQUESTED);
            b.setDepositRefundAttempts(1);
            b.setDepositRefundRequestedAt(OffsetDateTime.now());
            b.setDepositRefundError(null);
        } else {
            b.setDepositStatus(KEPT);
        }
        EventBooking saved = eventRepo.save(b);
        if (refund > 0) requestRefundAfterCommit(saved, refund, TYPE_REFUND, "Deposit refund " + saved.getBookingRef());
        if (keep > 0) afterCommit(() -> eventBookingService.publish("event.booking.deposit.kept", saved));
        return saved;
    }

    /** What the vendor keeps is theirs: add it to the booking's and the assignment's payout. */
    private void addToPayout(EventBooking b, long paise) {
        b.setChefEarningsPaise((b.getChefEarningsPaise() == null ? 0 : b.getChefEarningsPaise()) + paise);
        for (EventBookingVendor v : assignmentRepo.findByEventBookingIdOrderByCreatedAtDesc(b.getId())) {
            if (v.getStatus() != VendorAssignmentStatus.CANCELLED) {
                if ("PAID".equals(v.getPayoutStatus())) {
                    // Already paid out: a person has to settle this difference with the vendor.
                    log.warn("{}: {} paise of the deposit came after the vendor was paid", b.getBookingRef(), paise);
                    if (paise > 0) afterCommit(() -> tellTeamToPay(b, paise));
                    break;
                }
                v.setPayoutPaise((v.getPayoutPaise() == null ? 0 : v.getPayoutPaise()) + paise);
                assignmentRepo.save(v);
                break;
            }
        }
    }

    private void tellTeamToPay(EventBooking b, long paise) {
        try {
            kafka.send("event.booking.reminder", b.getId().toString(), JSON.writeValueAsString(Map.of("kind", "DAMAGE_PAY_VENDOR",
                    "bookingId", b.getId().toString(), "bookingRef", b.getBookingRef(), "claimPaise", paise)));
        } catch (Exception e) {
            log.warn("Pay-vendor alert for {} not sent: {}", b.getBookingRef(), e.getMessage());
        }
    }

    // ── Admin ──────────────────────────────────────────────────────────────

    /** Admin gives back part (or all) of what the vendor kept, e.g. after a dispute. Once per booking. */
    @Transactional
    public EventBooking adminAdjust(UUID bookingId, long refundPaise, String note) {
        EventBooking b = eventRepo.findById(bookingId).orElseThrow(() -> new NoSuchElementException("Booking not found"));
        long kept = b.getDepositKeptPaise() == null ? 0 : b.getDepositKeptPaise();
        if (kept <= 0) throw new IllegalStateException("The vendor didn't keep any of this deposit");
        if (b.getDepositAdjustStatus() != null && !REFUND_FAILED.equals(b.getDepositAdjustStatus())) {
            throw new IllegalStateException("A deposit adjustment was already made on this booking");
        }
        if (refundPaise < 100 || refundPaise > kept) {
            throw new IllegalArgumentException("Refund between ₹1 and the " + rupees(kept) + " the vendor kept");
        }
        if (note == null || note.isBlank()) throw new IllegalArgumentException("Add a note saying why");
        boolean retry = REFUND_FAILED.equals(b.getDepositAdjustStatus());
        if (retry && b.getDepositAdjustPaise() != null && refundPaise != b.getDepositAdjustPaise()) {
            throw new IllegalArgumentException("Retry the failed adjustment with the same amount: " + rupees(b.getDepositAdjustPaise()));
        }
        if (!retry) {
            b.setDepositKeptPaise(kept - refundPaise);
            addToPayout(b, -refundPaise);
        }
        b.setDepositAdjustPaise(refundPaise);
        b.setDepositAdjustNote(note.trim().length() > 500 ? note.trim().substring(0, 500) : note.trim());
        b.setDepositAdjustStatus(REFUND_REQUESTED);
        EventBooking saved = eventRepo.save(b);
        requestRefundAfterCommit(saved, refundPaise, TYPE_ADJUST, "Deposit adjustment " + saved.getBookingRef());
        log.info("Admin deposit adjustment for {}: refund {} of kept {}", saved.getBookingRef(), refundPaise, kept);
        return saved;
    }

    /** Admin: resend a failed (or unanswered) deposit refund now. */
    @Transactional
    public EventBooking adminRetry(UUID bookingId) {
        EventBooking b = eventRepo.findById(bookingId).orElseThrow(() -> new NoSuchElementException("Booking not found"));
        if (!REFUND_FAILED.equals(b.getDepositStatus()) && !REFUND_REQUESTED.equals(b.getDepositStatus())) {
            throw new IllegalStateException("There's no deposit refund to retry on this booking");
        }
        return resend(b);
    }

    // ── Schedulers ─────────────────────────────────────────────────────────

    /**
     * Full refund when the vendor hasn't reported a problem within the grace period after the
     * rental ended; also re-sends refunds that got no answer or failed (a few times).
     */
    @Scheduled(fixedDelayString = "${services.deposit.check-ms:1800000}", initialDelay = 240000)
    @Transactional
    public void sweep() {
        LocalDate today = LocalDate.now(IST);
        OffsetDateTime cutoff = OffsetDateTime.now().minusMinutes(30);
        for (EventBooking b : eventRepo.findByDepositStatusIn(List.of(UNPAID, HELD, REFUND_REQUESTED, REFUND_FAILED))) {
            try {
                if (UNPAID.equals(b.getDepositStatus())) {
                    if (b.getStatus() == EventBookingStatus.CANCELLED) onCancelled(b);   // declined / lapsed request
                    continue;
                }
                if (HELD.equals(b.getDepositStatus())) {
                    if (b.getStatus() == EventBookingStatus.CANCELLED) { onCancelled(b); continue; }
                    if (b.getStatus() != EventBookingStatus.ADVANCE_PAID
                            && b.getStatus() != EventBookingStatus.IN_PROGRESS
                            && b.getStatus() != EventBookingStatus.COMPLETED) continue;
                    LocalDate end = rentalEnd(b);
                    if (end != null && today.isAfter(end.plusDays(autoRefundDays))) {
                        settle(b, 0, null, null, AUTO_REFUND_NOTE + ": no problem reported within "
                                + autoRefundDays + " days of the rental ending");
                        log.info("Deposit for {} refunded automatically (rental ended {})", b.getBookingRef(), end);
                    }
                } else {
                    int attempts = b.getDepositRefundAttempts() == null ? 0 : b.getDepositRefundAttempts();
                    OffsetDateTime last = b.getDepositRefundRequestedAt();
                    if (attempts < MAX_AUTO_ATTEMPTS && (last == null || last.isBefore(cutoff))) resend(b);
                }
            } catch (Exception e) {
                log.warn("Deposit sweep failed for {}: {}", b.getBookingRef(), e.getMessage());
            }
        }
    }

    private EventBooking resend(EventBooking b) {
        long refund = b.getDepositRefundPaise() == null ? 0 : b.getDepositRefundPaise();
        if (refund <= 0) throw new IllegalStateException("Nothing to refund");
        b.setDepositStatus(REFUND_REQUESTED);
        b.setDepositRefundAttempts((b.getDepositRefundAttempts() == null ? 0 : b.getDepositRefundAttempts()) + 1);
        b.setDepositRefundRequestedAt(OffsetDateTime.now());
        EventBooking saved = eventRepo.save(b);
        requestRefundAfterCommit(saved, refund, TYPE_REFUND, "Deposit refund " + saved.getBookingRef());
        return saved;
    }

    /** Last rental day from the booking details (falls back to the start date). */
    static LocalDate rentalEnd(EventBooking b) {
        try {
            JsonNode md = JSON.readTree(b.getMenuDescription() == null ? "{}" : b.getMenuDescription());
            String end = md.path("endDate").asText(null);
            if (end == null) end = md.path("pickupDate").asText(null);   // orders from our own appliance page
            if (end != null && !end.isBlank()) return LocalDate.parse(end);
        } catch (Exception ignored) { /* not JSON */ }
        return b.getEventDate();
    }

    // ── Refund plumbing (payment-service via Kafka) ────────────────────────

    private void requestRefundAfterCommit(EventBooking b, long amountPaise, String type, String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bookingId", b.getId().toString());
        m.put("bookingRef", b.getBookingRef());
        m.put("razorpayPaymentId", b.getAdvanceRazorpayPaymentId());
        m.put("razorpayOrderId", b.getAdvanceRazorpayOrderId());
        m.put("amountPaise", amountPaise);
        m.put("reason", reason);
        m.put("type", type);
        String json;
        try { json = JSON.writeValueAsString(m); } catch (Exception e) { throw new IllegalStateException(e); }
        afterCommit(() -> {
            try {
                kafka.send("event.booking.refund.requested", b.getId().toString(), json);
                log.info("{} requested for {}: {} paise", type, b.getBookingRef(), amountPaise);
            } catch (Exception e) {
                log.warn("{} request for {} not sent ({}); the sweep will resend it", type, b.getBookingRef(), e.getMessage());
            }
        });
    }

    /** payment-service's answer for deposit refunds (driver settlements are handled elsewhere). */
    @KafkaListener(topics = "event.booking.refund.result", groupId = "services-deposit-refund-result")
    @Transactional
    public void onRefundResult(String message) {
        JsonNode r;
        try { r = JSON.readTree(message); } catch (Exception e) { return; }
        String type = r.path("type").asText("");
        if (!TYPE_REFUND.equals(type) && !TYPE_ADJUST.equals(type)) return;
        UUID id;
        try { id = UUID.fromString(r.path("bookingId").asText()); } catch (Exception e) { return; }
        eventRepo.findById(id).ifPresent(b -> applyResult(b, type, r.path("status").asText(""), r.path("error").asText(null)));
    }

    void applyResult(EventBooking b, String type, String status, String error) {
        boolean ok = "PROCESSED".equals(status);
        boolean failed = "FAILED".equals(status);
        if (!ok && !failed) return;   // PENDING: an earlier attempt is still in flight
        String err = error == null ? "Refund failed" : error.length() > 500 ? error.substring(0, 500) : error;
        if (TYPE_ADJUST.equals(type)) {
            b.setDepositAdjustStatus(ok ? REFUNDED : REFUND_FAILED);
        } else {
            if (!REFUND_REQUESTED.equals(b.getDepositStatus()) && !REFUND_FAILED.equals(b.getDepositStatus())) return;
            b.setDepositStatus(ok ? REFUNDED : REFUND_FAILED);
            if (ok) { b.setDepositRefundedAt(OffsetDateTime.now()); b.setDepositRefundError(null); }
            else b.setDepositRefundError(err);
        }
        EventBooking saved = eventRepo.save(b);
        log.info("Deposit {} for {}: {}{}", type, b.getBookingRef(), ok ? "refunded" : "FAILED", ok ? "" : " (" + err + ")");
        if (ok) {
            afterCommit(() -> eventBookingService.publish("event.booking.refunded", saved));
            return;
        }
        boolean extra = TYPE_ADJUST.equals(type);   // never retried by itself
        Long amount = extra ? b.getDepositAdjustPaise() : b.getDepositRefundPaise();
        int tries = extra || b.getDepositRefundAttempts() == null ? 1 : b.getDepositRefundAttempts();
        RefundAlert.send(kafka, b.getId(), b.getBookingRef(), extra ? "Extra deposit refund" : "Deposit refund",
                amount == null ? 0 : amount, tries, extra ? 1 : MAX_AUTO_ATTEMPTS, err, "service-bookings");
    }

    /** Deposit fields for booking events (notifications read refundAmountPaise on event.booking.refunded). */
    static Map<String, Object> eventFields(EventBooking b) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (depositOf(b) <= 0) return m;
        m.put("depositPaise", depositOf(b));
        if (b.getDepositStatus() != null) m.put("depositStatus", b.getDepositStatus());
        if (b.getDepositKeptPaise() != null) m.put("depositKeptPaise", b.getDepositKeptPaise());
        if (b.getDepositKeptReason() != null) m.put("depositKeptReason", b.getDepositKeptReason());
        if (REFUNDED.equals(b.getDepositAdjustStatus()) && b.getDepositAdjustPaise() != null) {
            m.put("refundAmountPaise", b.getDepositAdjustPaise());
        } else if (REFUNDED.equals(b.getDepositStatus()) && b.getDepositRefundPaise() != null) {
            m.put("refundAmountPaise", b.getDepositRefundPaise());
        }
        return m;
    }

    private static void afterCommit(Runnable r) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { r.run(); }
            });
        } else {
            r.run();
        }
    }

    static String rupees(long paise) {
        return "₹" + String.format(Locale.ENGLISH, "%,d", paise / 100);
    }
}
