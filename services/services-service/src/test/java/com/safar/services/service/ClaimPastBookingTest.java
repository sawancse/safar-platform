package com.safar.services.service;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.EventBookingStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZonedDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class ClaimPastBookingTest {

    private static String reason(EventBookingStatus status, String date, String now) {
        return EventBookingService.claimClosedReason(EventBooking.builder().status(status)
                .eventDate(date == null ? null : LocalDate.parse(date)).eventTime("09:00").build(), ZonedDateTime.parse(now));
    }

    @Test
    void onlyBookingsStillAheadCanBeClaimed() {
        assertThat(reason(EventBookingStatus.INQUIRY, "2026-12-28", "2026-12-28T08:59:00+05:30")).isNull();
        assertThat(reason(EventBookingStatus.INQUIRY, null, "2026-12-28T08:59:00+05:30")).isNull();
        assertThat(reason(EventBookingStatus.INQUIRY, "2026-12-28", "2026-12-28T09:00:00+05:30")).contains("passed");
        assertThat(reason(EventBookingStatus.ADVANCE_PAID, "2026-04-30", "2026-12-24T15:34:00+05:30")).contains("passed");
        assertThat(reason(EventBookingStatus.CANCELLED, "2027-01-30", "2026-12-28T09:00:00+05:30")).contains("closed");
    }
}
