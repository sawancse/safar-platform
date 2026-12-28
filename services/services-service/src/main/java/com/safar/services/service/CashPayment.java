package com.safar.services.service;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.EventBookingStatus;

/** What can be recorded as paid in cash on a service booking. No database, no clock. */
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

    private static boolean positive(Long v) {
        return v != null && v > 0;
    }
}
