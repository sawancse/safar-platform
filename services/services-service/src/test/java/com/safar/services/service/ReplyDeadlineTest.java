package com.safar.services.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class ReplyDeadlineTest {

    private static OffsetDateTime at(String s) { return OffsetDateTime.parse(s + ":00+05:30"); }

    private static OffsetDateTime deadline(String now, String date, String time) {
        return ReplyDeadline.of(at(now), 12, LocalDate.parse(date), time);
    }

    @Test
    void normallyTwelveHours() {
        assertThat(deadline("2026-12-25T08:06", "2026-12-26", "10:00")).isEqualTo(at("2026-12-25T20:06"));
    }

    @Test
    void neverLaterThanTwoHoursBeforeTheJob() {
        assertThat(deadline("2026-12-25T21:00", "2026-12-26", "10:00")).isEqualTo(at("2026-12-26T08:00"));
        assertThat(deadline("2026-12-25T21:00", "2026-12-26", "9:00 AM")).isEqualTo(at("2026-12-26T07:00"));
    }

    @Test
    void veryShortNotice_stillGetsHalfAnHour() {
        assertThat(deadline("2026-12-26T08:30", "2026-12-26", "10:00")).isEqualTo(at("2026-12-26T09:00"));
    }
}
