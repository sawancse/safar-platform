package com.safar.booking.service;

import com.safar.booking.entity.Booking;
import com.safar.booking.entity.enums.BookingStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

class OnlinePaymentDueTest {

    private Booking stay(BookingStatus status, String mode, Long prepaid, Long due) {
        return Booking.builder().status(status).paymentMode(mode).totalAmountPaise(100_000L)
                .prepaidAmountPaise(prepaid).dueAtPropertyPaise(due).build();
    }

    @Test
    void fullPriceForAPrepaidStay() {
        assertThat(OnlinePaymentDue.amounts(stay(BookingStatus.PENDING_PAYMENT, "PREPAID", null, null))).containsExactly(100_000L);
        assertThat(OnlinePaymentDue.amounts(stay(BookingStatus.CONFIRMED, "PREPAID", null, null))).isEmpty();
    }

    @Test
    void prepaidPartFirstThenTheBalance() {
        assertThat(OnlinePaymentDue.amounts(stay(BookingStatus.PENDING_PAYMENT, "PARTIAL_PREPAID", 30_000L, 70_000L))).containsExactly(30_000L);
        assertThat(OnlinePaymentDue.amounts(stay(BookingStatus.CONFIRMED, "PARTIAL_PREPAID", 30_000L, 70_000L))).containsExactly(70_000L);
        assertThat(OnlinePaymentDue.amounts(stay(BookingStatus.CONFIRMED, "PARTIAL_PREPAID", 30_000L, 0L))).isEmpty();
    }

    @Test
    void nothingOnlineWhenPayingAtTheProperty() {
        assertThat(OnlinePaymentDue.amounts(stay(BookingStatus.PENDING_PAYMENT, "PAY_AT_PROPERTY", 0L, 100_000L))).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = BookingStatus.class, names = {"DRAFT", "COMPLETED", "CANCELLED", "NO_SHOW"})
    void nothingForClosedOrDraftBookings(BookingStatus status) {
        assertThat(OnlinePaymentDue.amounts(stay(status, "PARTIAL_PREPAID", 30_000L, 70_000L))).isEmpty();
    }
}
