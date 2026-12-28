package com.safar.services.service;

import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.ChefBookingStatus;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.repository.ChefBookingRepository;
import com.safar.services.repository.EventBookingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.*;

/**
 * Customer paid but closed the browser before our checkout callback ran: Razorpay's signed
 * payment.captured webhook still reaches payment-service, which stores the captured payment.
 * This job finds bookings still waiting for an advance or balance, asks payment-service for
 * captured payments, and records them through the same path the checkout uses (amount is
 * re-checked by payment-service).
 *
 * Captures younger than GRACE are left alone so the customer's own callback (seconds after
 * paying) wins; the callback is idempotent if it arrives after this job.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PaymentReconciler {

    static final java.time.Duration GRACE = java.time.Duration.ofMinutes(2);
    static final int LOOKBACK_DAYS = 60;

    private final EventBookingRepository eventRepo;
    private final ChefBookingRepository chefRepo;
    private final EventBookingService eventBookingService;
    private final ChefBookingService chefBookingService;
    private final PaymentClient paymentClient;
    private final CancellationRefundService cancellationRefundService;

    /** Payments that didn't qualify (e.g. too small) — don't retry them every run. */
    private final Set<String> skipped = Collections.synchronizedSet(new HashSet<>());

    @Scheduled(fixedDelayString = "${services.payment-reconcile.ms:180000}", initialDelay = 120000)
    public void reconcile() {
        OffsetDateTime since = OffsetDateTime.now().minusDays(LOOKBACK_DAYS);
        refundPaidAfterCancel(since);
        refundCookPaidAfterCancel(since);
        List<EventBooking> events = eventRepo.findAwaitingPayment(since);
        List<ChefBooking> chefs = chefRepo.findAwaitingPayment(since);
        if (events.isEmpty() && chefs.isEmpty()) return;

        Set<UUID> ids = new HashSet<>();
        events.forEach(e -> ids.add(e.getId()));
        chefs.forEach(c -> ids.add(c.getId()));
        Map<UUID, List<PaymentClient.Captured>> byBooking = new HashMap<>();
        for (List<UUID> batch : batches(new ArrayList<>(ids), 400)) {
            for (PaymentClient.Captured c : paymentClient.capturedForBookings(batch)) {
                byBooking.computeIfAbsent(c.bookingId(), k -> new ArrayList<>()).add(c);
            }
        }
        if (byBooking.isEmpty()) return;

        OffsetDateTime cutoff = OffsetDateTime.now().minus(GRACE);
        for (EventBooking e : events) {
            for (PaymentClient.Captured c : usable(byBooking.get(e.getId()), cutoff,
                    e.getAdvanceRazorpayPaymentId(), e.getBalanceRazorpayPaymentId())) {
                try {
                    EventBooking fresh = eventRepo.findById(e.getId()).orElse(null);
                    if (fresh == null) break;
                    if (fresh.getStatus() == EventBookingStatus.CONFIRMED && fresh.getAdvanceRazorpayPaymentId() == null) {
                        eventBookingService.recordAdvancePayment(fresh, c.razorpayOrderId(), c.razorpayPaymentId());
                        log.info("Reconciled event {} advance from webhook payment {}", fresh.getBookingRef(), c.razorpayPaymentId());
                    } else if (fresh.getBalancePaidAt() == null && CashPayment.advancePaid(fresh)) {
                        eventBookingService.recordBalancePayment(fresh, c.razorpayOrderId(), c.razorpayPaymentId());
                        log.info("Reconciled event {} balance from webhook payment {}", fresh.getBookingRef(), c.razorpayPaymentId());
                    }
                    break;   // one payment per booking per run
                } catch (Exception ex) {
                    skipped.add(c.razorpayPaymentId());
                    log.warn("Could not reconcile payment {} for event {}: {}", c.razorpayPaymentId(), e.getBookingRef(), ex.getMessage());
                }
            }
        }
        for (ChefBooking b : chefs) {
            for (PaymentClient.Captured c : usable(byBooking.get(b.getId()), cutoff,
                    b.getRazorpayPaymentId(), b.getBalanceRazorpayPaymentId())) {
                try {
                    ChefBooking fresh = chefRepo.findById(b.getId()).orElse(null);
                    if (fresh == null) break;
                    if (fresh.getStatus() == ChefBookingStatus.PENDING_PAYMENT) {
                        chefBookingService.recordAdvancePayment(fresh, c.razorpayOrderId(), c.razorpayPaymentId());
                        log.info("Reconciled cook booking {} advance from webhook payment {}", fresh.getBookingRef(), c.razorpayPaymentId());
                    } else if (fresh.getBalancePaidAt() == null && CashPayment.advancePaid(fresh)) {
                        chefBookingService.recordBalancePayment(fresh, c.razorpayOrderId(), c.razorpayPaymentId());
                        log.info("Reconciled cook booking {} balance from webhook payment {}", fresh.getBookingRef(), c.razorpayPaymentId());
                    }
                    break;
                } catch (Exception ex) {
                    skipped.add(c.razorpayPaymentId());
                    log.warn("Could not reconcile payment {} for cook booking {}: {}", c.razorpayPaymentId(), b.getBookingRef(), ex.getMessage());
                }
            }
        }
    }

    /** A checkout left open can still be paid after the booking was cancelled: that money goes straight back. */
    private void refundPaidAfterCancel(OffsetDateTime since) {
        Map<UUID, EventBooking> cancelled = new HashMap<>();
        eventRepo.findCancelledSince(since).forEach(e -> cancelled.put(e.getId(), e));
        OffsetDateTime cutoff = OffsetDateTime.now().minus(GRACE);
        for (List<UUID> batch : batches(new ArrayList<>(cancelled.keySet()), 400)) {
            for (PaymentClient.Captured c : paymentClient.capturedForBookings(batch)) {
                EventBooking e = cancelled.get(c.bookingId());
                if (e == null || usable(List.of(c), cutoff, e.getAdvanceRazorpayPaymentId(), e.getBalanceRazorpayPaymentId()).isEmpty()) continue;
                try {
                    cancellationRefundService.onPaidAfterCancel(e.getId(), c);
                } catch (Exception ex) {
                    log.error("Payment {} on cancelled booking {} not refunded yet: {}", c.razorpayPaymentId(), e.getBookingRef(), ex.getMessage());
                }
            }
        }
    }

    /** The same for cook bookings. */
    private void refundCookPaidAfterCancel(OffsetDateTime since) {
        Map<UUID, ChefBooking> cancelled = new HashMap<>();
        chefRepo.findCancelledSince(since).forEach(b -> cancelled.put(b.getId(), b));
        OffsetDateTime cutoff = OffsetDateTime.now().minus(GRACE);
        for (List<UUID> batch : batches(new ArrayList<>(cancelled.keySet()), 400)) {
            for (PaymentClient.Captured c : paymentClient.capturedForBookings(batch)) {
                ChefBooking b = cancelled.get(c.bookingId());
                if (b == null || usable(List.of(c), cutoff, b.getRazorpayPaymentId(), b.getBalanceRazorpayPaymentId()).isEmpty()) continue;
                try {
                    cancellationRefundService.onCookPaidAfterCancel(b.getId(), c);
                } catch (Exception ex) {
                    log.error("Payment {} on cancelled cook booking {} not refunded yet: {}", c.razorpayPaymentId(), b.getBookingRef(), ex.getMessage());
                }
            }
        }
    }

    /** Captures not yet used on this booking, old enough, and not previously rejected. */
    List<PaymentClient.Captured> usable(List<PaymentClient.Captured> captured, OffsetDateTime cutoff, String... usedIds) {
        if (captured == null) return List.of();
        Set<String> used = new HashSet<>();
        for (String u : usedIds) if (u != null) used.add(u);
        List<PaymentClient.Captured> out = new ArrayList<>();
        for (PaymentClient.Captured c : captured) {
            if (c.razorpayPaymentId() == null || used.contains(c.razorpayPaymentId()) || skipped.contains(c.razorpayPaymentId())) continue;
            if (c.capturedAt() != null && c.capturedAt().isAfter(cutoff)) continue;   // give the checkout callback time
            out.add(c);
        }
        out.sort(Comparator.comparing(PaymentClient.Captured::capturedAt, Comparator.nullsLast(Comparator.naturalOrder())));
        return out;
    }

    private static <T> List<List<T>> batches(List<T> all, int size) {
        List<List<T>> out = new ArrayList<>();
        for (int i = 0; i < all.size(); i += size) out.add(all.subList(i, Math.min(all.size(), i + size)));
        return out;
    }
}
