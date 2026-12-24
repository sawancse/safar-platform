package com.safar.booking.service;

import com.safar.booking.entity.Booking;
import com.safar.booking.entity.enums.BookingStatus;

import java.util.List;

/** What a guest may pay online for a stay right now. payment-service refuses any other amount. */
public final class OnlinePaymentDue {

    private OnlinePaymentDue() {}

    /** Accepted amounts in paise; empty when nothing can be paid online. */
    public static List<Long> amounts(Booking b) {
        boolean partial = "PARTIAL_PREPAID".equals(b.getPaymentMode());
        Long due = null;
        if (b.getStatus() == BookingStatus.PENDING_PAYMENT) {
            if (partial && b.getPrepaidAmountPaise() != null) due = b.getPrepaidAmountPaise();
            else if (!"PAY_AT_PROPERTY".equals(b.getPaymentMode())) due = b.getTotalAmountPaise();
        } else if (b.getStatus() == BookingStatus.CONFIRMED && partial) {
            due = b.getDueAtPropertyPaise();   // same rule as PaymentEventConsumer's balance payment
        }
        return due != null && due > 0 ? List.of(due) : List.of();
    }
}
