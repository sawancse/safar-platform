package com.safar.services.service;

import com.safar.services.entity.CancellationRefund;
import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.ChefBookingStatus;
import com.safar.services.entity.enums.EventBookingStatus;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What was paid, what is due and where the deposit is, in order, for the customer's Payment tab.
 * Built from the booking; payment-service only adds the time of online payments.
 */
public final class PaymentTimeline {

    /**
     * @param kind         ADVANCE, BALANCE, CANCELLED (amount 0), ADVANCE_REFUND, BALANCE_REFUND, DEPOSIT_KEPT,
     *                     DEPOSIT_REFUND or DEPOSIT_EXTRA_REFUND
     * @param state        PAID, DUE, LATER (not yet), ON_HOLD (damage claim), DONE, STARTED, DELAYED
     *                     or NONE (cancelled, but no refund of this payment is recorded)
     * @param at           null when it hasn't happened or the time isn't known
     * @param method       ONLINE, CASH or null when not known
     * @param depositPaise refundable deposit included in the amount
     */
    public record Step(String kind, String state, long amountPaise, OffsetDateTime at, String method, long depositPaise) {}

    private PaymentTimeline() {}

    public static List<Step> of(EventBooking b, List<PaymentClient.Captured> captured, List<CancellationRefund> refunds) {
        List<Step> out = new ArrayList<>();
        EventBookingStatus st = b.getStatus();
        if (st == null || st == EventBookingStatus.INQUIRY || st == EventBookingStatus.QUOTED) return out;
        boolean cancelled = st == EventBookingStatus.CANCELLED;
        // Older rows can be past the advance without a payment id: paid, but how and when isn't known
        boolean paid = b.getAdvanceRazorpayPaymentId() != null || b.getAdvanceCashAt() != null
                || (!cancelled && st != EventBookingStatus.CONFIRMED);
        money(out, zero(b.getAdvanceAmountPaise()), DepositService.depositOf(b), paid, b.getAdvanceRazorpayPaymentId(), b.getAdvanceCashAt(),
                zero(b.getBalanceAmountPaise()), b.getBalancePaidAt(), b.getBalanceRazorpayPaymentId(), b.getBalanceCashAt(), cancelled, captured);
        if (cancelled) cancelled(out, b.getCancelledAt(), refunds);

        long kept = zero(b.getDepositKeptPaise()), refund = zero(b.getDepositRefundPaise());
        if (kept > 0) out.add(new Step("DEPOSIT_KEPT", "DONE", kept, b.getDepositReturnedAt(), null, 0));
        if (DepositService.HELD.equals(b.getDepositStatus()) || DepositService.CLAIMED.equals(b.getDepositStatus())) {
            out.add(new Step("DEPOSIT_REFUND", DepositService.HELD.equals(b.getDepositStatus()) ? "LATER" : "ON_HOLD",
                    DepositService.depositOf(b), null, null, 0));
        }
        String state = refundState(b.getDepositStatus());
        if (refund > 0 && state != null) {
            out.add(new Step("DEPOSIT_REFUND", state, refund,
                    "DONE".equals(state) ? b.getDepositRefundedAt() : b.getDepositRefundRequestedAt(), null, 0));
        }
        String extra = refundState(b.getDepositAdjustStatus());
        if (zero(b.getDepositAdjustPaise()) > 0 && extra != null) {
            out.add(new Step("DEPOSIT_EXTRA_REFUND", extra, b.getDepositAdjustPaise(), null, null, 0));
        }
        return out;
    }

    public static List<Step> of(ChefBooking b, List<PaymentClient.Captured> captured, List<CancellationRefund> refunds) {
        List<Step> out = new ArrayList<>();
        ChefBookingStatus st = b.getStatus();
        boolean closed = st == null || st == ChefBookingStatus.CANCELLED || st == ChefBookingStatus.NO_SHOW;
        boolean paid = CashPayment.advancePaid(b);
        // What was paid, not the current advance: a changed order changes that one
        long advance = paid && zero(b.getAdvancePaidPaise()) > 0 ? b.getAdvancePaidPaise() : zero(b.getAdvanceAmountPaise());
        money(out, advance, 0, paid, b.getRazorpayPaymentId(), b.getAdvanceCashAt(), zero(b.getBalanceAmountPaise()),
                b.getBalancePaidAt(), b.getBalanceRazorpayPaymentId(), b.getBalanceCashAt(), closed, captured);
        if (st == ChefBookingStatus.CANCELLED) cancelled(out, b.getCancelledAt(), refunds);
        return out;
    }

    private static void money(List<Step> out, long advance, long deposit, boolean advancePaid, String advanceId, OffsetDateTime advanceCash,
                              long balance, OffsetDateTime balancePaid, String balanceId, OffsetDateTime balanceCash,
                              boolean closed, List<PaymentClient.Captured> captured) {
        if (advance > 0 && (advancePaid || !closed)) {
            out.add(!advancePaid ? new Step("ADVANCE", "DUE", advance, null, null, deposit)
                    : new Step("ADVANCE", "PAID", advance, advanceCash != null ? advanceCash : capturedAt(captured, advanceId),
                            method(advanceCash, advanceId), deposit));
        }
        if (balance <= 0) return;
        // A payment that arrived after the cancellation has an id but never marked the balance paid
        if (balancePaid != null || (closed && balanceId != null)) {
            out.add(new Step("BALANCE", "PAID", balance, balancePaid != null ? balancePaid : capturedAt(captured, balanceId),
                    method(balanceCash, balanceId), 0));
        }
        else if (!closed) out.add(new Step("BALANCE", advancePaid || advance == 0 ? "DUE" : "LATER", balance, null, null, 0));
    }

    /** What came back of each payment. The deposit inside the advance has its own line, see DepositService. */
    private static void cancelled(List<Step> out, OffsetDateTime at, List<CancellationRefund> refunds) {
        List<Step> paid = List.copyOf(out);
        if (paid.isEmpty()) return;   // nothing was paid, so there is nothing to tell
        out.add(new Step("CANCELLED", "DONE", 0, at, null, 0));
        for (Step p : paid) {
            boolean advance = "ADVANCE".equals(p.kind());
            String kind = advance ? "ADVANCE_REFUND" : "BALANCE_REFUND";
            long amount = p.amountPaise() - p.depositPaise();
            CancellationRefund r = refunds.stream()
                    .filter(x -> (advance ? CancellationRefundService.ADVANCE : CancellationRefundService.BALANCE).equals(x.getKind()))
                    .findFirst().orElse(null);
            if (r == null) {
                if (amount > 0) out.add(new Step(kind, "NONE", amount, null, p.method(), 0));
            } else if (CancellationRefundService.PROCESSED.equals(r.getStatus())) {
                long back = r.getRefundedPaise() == null ? amount : r.getRefundedPaise();
                if (back > 0) out.add(new Step(kind, "DONE", back, r.getProcessedAt(), null, 0));
            } else if (amount > 0) {
                out.add(new Step(kind, CancellationRefundService.FAILED.equals(r.getStatus()) ? "DELAYED" : "STARTED",
                        amount, r.getRequestedAt(), null, 0));
            }
        }
    }

    private static String refundState(String status) {
        if (status == null) return null;
        return switch (status) {
            case DepositService.REFUNDED -> "DONE";
            case DepositService.REFUND_REQUESTED -> "STARTED";
            case DepositService.REFUND_FAILED -> "DELAYED";
            default -> null;
        };
    }

    private static String method(OffsetDateTime cash, String paymentId) {
        return cash != null ? "CASH" : paymentId != null ? "ONLINE" : null;
    }

    private static OffsetDateTime capturedAt(List<PaymentClient.Captured> captured, String paymentId) {
        if (paymentId == null) return null;
        return captured.stream().filter(c -> paymentId.equals(c.razorpayPaymentId()))
                .map(PaymentClient.Captured::capturedAt).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private static long zero(Long v) {
        return v == null ? 0 : v;
    }
}
