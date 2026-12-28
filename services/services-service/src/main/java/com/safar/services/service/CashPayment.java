package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.ChefBookingStatus;
import com.safar.services.entity.enums.EventBookingStatus;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** What can be recorded as paid in cash on a service or cook booking. No database, no clock. */
public final class CashPayment {

    private CashPayment() {}

    /** Which parts are being paid in cash now. */
    record Due(boolean advance, boolean balance) {}

    public static boolean advancePaid(EventBooking b) {
        return b.getAdvanceRazorpayPaymentId() != null || b.getAdvanceCashAt() != null;
    }

    /** @param all everything still due; false = only the advance */
    static Due due(EventBooking b, boolean all) {
        EventBookingStatus st = b.getStatus();
        if (st == EventBookingStatus.CANCELLED) throw new IllegalStateException("This booking is cancelled");
        if (st == null || st == EventBookingStatus.INQUIRY || st == EventBookingStatus.QUOTED) {
            throw new IllegalStateException("The booking must be confirmed before a payment is recorded");
        }
        boolean advance = positive(b.getAdvanceAmountPaise()) && !advancePaid(b);
        boolean balance = all && positive(b.getBalanceAmountPaise()) && b.getBalancePaidAt() == null;
        if (!advance && !balance) throw new IllegalStateException(all ? "Nothing is due on this booking" : "The advance is already paid");
        if (advance && DepositService.depositOf(b) > 0) {
            throw new IllegalStateException("This rental has a refundable deposit, so the advance must be paid online");
        }
        if (balance && DriverBookingService.needsSettlement(b.getMenuDescription())) {
            throw new IllegalStateException("The driver must enter the final bill before the balance is recorded");
        }
        return new Due(advance, balance);
    }

    /** Cash recorded on this booking so far. */
    public static long paidPaise(EventBooking b) {
        return (b.getAdvanceCashAt() != null && b.getAdvanceAmountPaise() != null ? b.getAdvanceAmountPaise() : 0)
                + (b.getBalanceCashAt() != null && b.getBalanceAmountPaise() != null ? b.getBalanceAmountPaise() : 0);
    }

    // ── Cook bookings ─────────────────────────────────────────

    public static boolean advancePaid(ChefBooking b) {
        return b.getRazorpayPaymentId() != null || b.getAdvanceCashAt() != null;
    }

    static Due due(ChefBooking b, boolean all) {
        ChefBookingStatus st = b.getStatus();
        if (st == null || st == ChefBookingStatus.CANCELLED || st == ChefBookingStatus.NO_SHOW) {
            throw new IllegalStateException("This booking is closed");
        }
        boolean advance = positive(b.getAdvanceAmountPaise()) && !advancePaid(b);
        boolean balance = all && positive(b.getBalanceAmountPaise()) && b.getBalancePaidAt() == null;
        if (!advance && !balance) throw new IllegalStateException(all ? "Nothing is due on this booking" : "The advance is already paid");
        return new Due(advance, balance);
    }

    /** Cash so far. The advance is what was paid, not the current advance: a changed order changes that one. */
    public static long paidPaise(ChefBooking b) {
        return (b.getAdvanceCashAt() != null && b.getAdvancePaidPaise() != null ? b.getAdvancePaidPaise() : 0)
                + (b.getBalanceCashAt() != null && b.getBalanceAmountPaise() != null ? b.getBalanceAmountPaise() : 0);
    }

    // ── Shared ────────────────────────────────────────────────

    /** The customer may have paid online a moment ago: recording cash too would hide that payment. */
    static void ensureNoUnrecordedOnlinePayment(PaymentClient payments, UUID bookingId, String... recorded) {
        Set<UUID> captured = payments.bookingsWithCapturedPayment(List.of(bookingId));
        if (captured == null) throw new IllegalStateException("Could not check online payments. Please try again in a minute");
        if (captured.contains(bookingId) && payments.capturedForBookings(List.of(bookingId)).stream()
                .anyMatch(c -> !Arrays.asList(recorded).contains(c.razorpayPaymentId()))) {
            throw new IllegalStateException("The customer has paid online for this booking. Wait a few minutes for it to show, or check Razorpay");
        }
    }

    static String note(String note) {
        String n = note == null ? "" : note.trim();
        return n.isEmpty() ? null : n.length() > 300 ? n.substring(0, 300) : n;
    }

    /** For our team: cash can't go back through Razorpay, a person has to settle it. */
    static String cancelledMessage(UUID bookingId, String ref, long cashPaise, boolean byCustomer) throws Exception {
        return new ObjectMapper().writeValueAsString(Map.of("kind", "CASH_CANCELLED", "bookingId", bookingId.toString(),
                "bookingRef", ref == null ? "" : ref, "cashPaise", cashPaise, "byCustomer", byCustomer));
    }

    private static boolean positive(Long v) {
        return v != null && v > 0;
    }
}
