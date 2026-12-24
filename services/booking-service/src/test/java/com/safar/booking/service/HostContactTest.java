package com.safar.booking.service;

import com.safar.booking.entity.Booking;
import com.safar.booking.entity.enums.BookingStatus;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** When a host may see the guest's phone, email and ID number. */
class HostContactTest {

    private static boolean open(BookingStatus status, OffsetDateTime completedAt) {
        Booking b = new Booking();
        b.setStatus(status);
        b.setCompletedAt(completedAt);
        return BookingService.contactOpen(b);
    }

    @Test
    void opensWhenConfirmed_closesTwoDaysAfterCheckout() {
        assertThat(open(BookingStatus.PENDING_PAYMENT, null)).isFalse();
        assertThat(open(BookingStatus.CONFIRMED, null)).isTrue();
        assertThat(open(BookingStatus.CHECKED_IN, null)).isTrue();
        assertThat(open(BookingStatus.COMPLETED, OffsetDateTime.now().minusHours(47))).isTrue();
        assertThat(open(BookingStatus.COMPLETED, OffsetDateTime.now().minusHours(49))).isFalse();
        assertThat(open(BookingStatus.CANCELLED, null)).isFalse();
        assertThat(open(BookingStatus.NO_SHOW, null)).isFalse();
    }
}
