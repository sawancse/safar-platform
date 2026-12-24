package com.safar.services.service;

import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.ChefBookingStatus;

import java.util.ArrayList;
import java.util.List;

/**
 * What a customer may pay online for a service booking right now. payment-service
 * refuses any other amount. Same order as recordAdvancePayment / recordBalancePayment.
 */
public final class OnlinePaymentDue {

    private OnlinePaymentDue() {}

    /** Accepted amounts in paise; empty when nothing can be paid. */
    public static List<Long> amounts(EventBooking e) {
        List<Long> out = new ArrayList<>();
        if (e.getStatus() == null) return out;
        switch (e.getStatus()) {
            case CONFIRMED -> {
                if (positive(e.getAdvanceAmountPaise())) {
                    out.add(e.getAdvanceAmountPaise());
                    // Cakes are paid in full when ordered.
                    if ("DESIGNER_CAKE".equals(EventBookingService.menuType(e.getMenuDescription()))) {
                        add(out, e.getTotalAmountPaise());
                    }
                } else if (e.getBalancePaidAt() == null) {
                    add(out, e.getBalanceAmountPaise());
                }
            }
            case ADVANCE_PAID, IN_PROGRESS, COMPLETED -> {
                if (e.getBalancePaidAt() == null) add(out, e.getBalanceAmountPaise());
            }
            default -> { }   // INQUIRY, QUOTED, CANCELLED
        }
        return out;
    }

    public static List<Long> amounts(ChefBooking b) {
        List<Long> out = new ArrayList<>();
        if (b.getStatus() == null || b.getStatus() == ChefBookingStatus.CANCELLED || b.getStatus() == ChefBookingStatus.NO_SHOW) return out;
        if (b.getStatus() == ChefBookingStatus.PENDING_PAYMENT) add(out, b.getAdvanceAmountPaise());
        else if (b.getBalancePaidAt() == null) add(out, b.getBalanceAmountPaise());
        return out;
    }

    private static boolean positive(Long v) { return v != null && v > 0; }

    private static void add(List<Long> out, Long v) { if (positive(v) && !out.contains(v)) out.add(v); }
}
