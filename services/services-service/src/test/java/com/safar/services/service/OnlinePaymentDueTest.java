package com.safar.services.service;

import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.ChefBookingStatus;
import com.safar.services.entity.enums.EventBookingStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class OnlinePaymentDueTest {

    private EventBooking event(EventBookingStatus status, String type) {
        return EventBooking.builder().status(status).menuDescription("{\"type\":\"" + type + "\"}")
                .totalAmountPaise(30_000L).advanceAmountPaise(3_000L).balanceAmountPaise(27_000L).build();
    }

    @ParameterizedTest
    @EnumSource(value = EventBookingStatus.class, names = {"INQUIRY", "QUOTED", "CANCELLED"})
    void nothingBeforeTheVendorAcceptsOrAfterCancelling(EventBookingStatus status) {
        assertThat(OnlinePaymentDue.amounts(event(status, "MEHENDI"))).isEmpty();
    }

    @Test
    void onlyTheAdvanceOnceAccepted() {
        assertThat(OnlinePaymentDue.amounts(event(EventBookingStatus.CONFIRMED, "MEHENDI"))).containsExactly(3_000L);
    }

    @Test
    void cakesMayBePaidInFull() {
        assertThat(OnlinePaymentDue.amounts(event(EventBookingStatus.CONFIRMED, "DESIGNER_CAKE"))).containsExactly(3_000L, 30_000L);
    }

    @ParameterizedTest
    @EnumSource(value = EventBookingStatus.class, names = {"ADVANCE_PAID", "IN_PROGRESS", "COMPLETED"})
    void theBalanceAfterTheAdvanceAndOnlyOnce(EventBookingStatus status) {
        EventBooking e = event(status, "MEHENDI");
        assertThat(OnlinePaymentDue.amounts(e)).containsExactly(27_000L);
        e.setBalancePaidAt(OffsetDateTime.now());
        assertThat(OnlinePaymentDue.amounts(e)).isEmpty();
    }

    @Test
    void cookBookings() {
        ChefBooking b = ChefBooking.builder().status(ChefBookingStatus.PENDING_PAYMENT)
                .advanceAmountPaise(3_000L).balanceAmountPaise(27_000L).build();
        assertThat(OnlinePaymentDue.amounts(b)).containsExactly(3_000L);
        b.setStatus(ChefBookingStatus.CONFIRMED);
        assertThat(OnlinePaymentDue.amounts(b)).containsExactly(27_000L);
        b.setStatus(ChefBookingStatus.CANCELLED);
        assertThat(OnlinePaymentDue.amounts(b)).isEmpty();
    }
}
