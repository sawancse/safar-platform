package com.safar.services.service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/**
 * When a vendor must answer a booking request. Normally N hours, but never later than two hours
 * before the job starts, so the customer still has time to book someone else.
 */
final class ReplyDeadline {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final long HOURS_BEFORE_START = 2;
    /** Very short notice: the vendor still gets this long. */
    static final long MIN_MINUTES = 30;

    private ReplyDeadline() {}

    static OffsetDateTime of(OffsetDateTime now, long hours, LocalDate date, String time) {
        OffsetDateTime normal = now.plusHours(hours);
        if (date == null) return normal;
        OffsetDateTime latest = date.atTime(BookingTime.parse(time)).atZone(IST).toOffsetDateTime()
                .minusHours(HOURS_BEFORE_START);
        OffsetDateTime earliest = now.plusMinutes(MIN_MINUTES);
        OffsetDateTime deadline = latest.isBefore(normal) ? latest : normal;
        return deadline.isBefore(earliest) ? earliest : deadline;
    }
}
