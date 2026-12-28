package com.safar.services.scheduler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

import static com.safar.services.scheduler.UnpaidBookingExpiryJob.IST;

/** Which reminders a service booking needs right now (PRD reminders R1-R6). No database, no clock. */
final class EventReminderRules {

    enum Kind { REPLY_1, REPLY_2, ADVANCE_1, ADVANCE_2, VISIT, TOMORROW, TODAY, BALANCE_1, BALANCE_2 }

    /** @param forDate a changed date is a new reminder */
    record Due(Kind kind, LocalDate forDate) {}

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final LocalTime DAY_START = LocalTime.of(8, 0);
    private static final LocalTime DAY_END = LocalTime.of(21, 0);
    private static final LocalTime REPLY_START = LocalTime.of(7, 0);
    private static final LocalTime REPLY_END = LocalTime.of(22, 0);
    /** A vendor silent for this long is reminded, and our team and the customer are told. */
    private static final Duration FIRST_REPLY = Duration.ofHours(2);
    private static final Duration LAST_REPLY = Duration.ofHours(2);
    private static final LocalTime EVENING = LocalTime.of(18, 0);

    private EventReminderRules() {}

    /**
     * @param since      bookings made before this only get visit, tomorrow and today reminders (null = all of them)
     */
    static List<Due> due(EventBooking b, ZonedDateTime now, OffsetDateTime since) {
        List<Due> out = new ArrayList<>();
        ZonedDateTime ist = now.withZoneSameInstant(IST);
        LocalDate today = ist.toLocalDate();
        LocalTime clock = ist.toLocalTime();
        boolean daytime = !clock.isBefore(DAY_START) && clock.isBefore(DAY_END);
        boolean evening = daytime && !clock.isBefore(EVENING);
        boolean paid = com.safar.services.service.CashPayment.advancePaid(b);
        EventBookingStatus st = b.getStatus();
        boolean unpaid = !paid && (st == EventBookingStatus.INQUIRY || st == EventBookingStatus.QUOTED
                || st == EventBookingStatus.CONFIRMED);
        boolean booked = paid && st == EventBookingStatus.ADVANCE_PAID && b.getJobStartedAt() == null;

        // R5 is the only one allowed outside 08:00-21:00: some jobs start early
        LocalTime start = UnpaidBookingExpiryJob.parseTime(b.getEventTime());
        if (booked && today.equals(b.getEventDate()) && !LocalTime.MIDNIGHT.equals(start)) {
            Duration left = Duration.between(clock, start);
            if (!left.isNegative() && !left.isZero() && left.compareTo(Duration.ofHours(3)) <= 0) {
                out.add(new Due(Kind.TODAY, b.getEventDate()));
            }
        }
        if (!daytime) return out;

        LocalDate visit = visitDate(b);
        if (evening && unpaid && visit != null && visit.equals(today.plusDays(1))) out.add(new Due(Kind.VISIT, visit));
        if (evening && booked && today.plusDays(1).equals(b.getEventDate())) {
            out.add(new Due(Kind.TOMORROW, b.getEventDate()));
        }

        // Nothing below for bookings made before reminders were switched on: no burst on day one
        if (since == null || b.getCreatedAt() == null || b.getCreatedAt().isBefore(since)) return out;

        OffsetDateTime quoted = b.getConfirmedAt() != null ? b.getConfirmedAt() : b.getQuotedAt();
        if (unpaid && st != EventBookingStatus.INQUIRY && quoted != null
                && b.getAdvanceAmountPaise() != null && b.getAdvanceAmountPaise() > 0
                && !UnpaidBookingExpiryJob.startPassed(b.getEventDate(), b.getEventTime(), ist)) {
            long hours = Duration.between(quoted, now).toHours();
            LocalDate day = quoted.atZoneSameInstant(IST).toLocalDate();
            if (hours >= 24 && hours < 72) out.add(new Due(Kind.ADVANCE_2, day));
            else if (hours >= 2 && hours < 24) out.add(new Due(Kind.ADVANCE_1, day));
        }

        boolean balance = b.getBalancePaidAt() == null && b.getBalanceAmountPaise() != null && b.getBalanceAmountPaise() > 0;
        if (balance && booked && today.plusDays(2).equals(b.getEventDate())) {
            out.add(new Due(Kind.BALANCE_1, b.getEventDate()));
        }
        if (balance && paid && st == EventBookingStatus.COMPLETED && b.getCompletedAt() != null
                && b.getCompletedAt().isAfter(now.toOffsetDateTime().minusHours(24))) {
            out.add(new Due(Kind.BALANCE_2, b.getCompletedAt().atZoneSameInstant(IST).toLocalDate()));
        }
        return out;
    }

    /**
     * The vendor still has to confirm a request or a paid booking: one reminder after two hours (halfway
     * if there is less time), a last one shortly before the deadline. Sent 07:00-22:00, longer than the
     * others, because the request closes by itself.
     *
     * @param paidHours time a vendor gets to accept a paid booking; it starts at the payment, not at the order
     */
    static Due replyDue(EventBooking b, EventBookingVendor assignment, ZonedDateTime now, long paidHours) {
        boolean paid = b.getStatus() == EventBookingStatus.ADVANCE_PAID;
        if ((b.getStatus() != EventBookingStatus.INQUIRY && !paid) || assignment == null
                || assignment.getStatus() != VendorAssignmentStatus.ASSIGNED || assignment.getRespondBy() == null) return null;
        LocalTime clock = now.withZoneSameInstant(IST).toLocalTime();
        if (clock.isBefore(REPLY_START) || !clock.isBefore(REPLY_END)) return null;
        OffsetDateTime at = now.toOffsetDateTime();
        OffsetDateTime deadline = assignment.getRespondBy();
        OffsetDateTime asked = assignment.getAssignedAt() != null ? assignment.getAssignedAt() : b.getCreatedAt();
        if (paid && (asked == null || asked.isBefore(deadline.minusHours(paidHours)))) asked = deadline.minusHours(paidHours);
        if (asked == null || !at.isBefore(deadline)) return null;
        Duration window = Duration.between(asked, deadline);
        Duration last = window.dividedBy(4).compareTo(LAST_REPLY) < 0 ? window.dividedBy(4) : LAST_REPLY;
        LocalDate day = deadline.atZoneSameInstant(IST).toLocalDate();
        if (!at.isBefore(deadline.minus(last))) return new Due(Kind.REPLY_2, day);
        Duration first = window.dividedBy(2).compareTo(FIRST_REPLY) < 0 ? window.dividedBy(2) : FIRST_REPLY;
        return at.isBefore(asked.plus(first)) ? null : new Due(Kind.REPLY_1, day);
    }

    static LocalDate visitDate(EventBooking b) {
        try {
            return LocalDate.parse(visit(b).path("date").asText(""));
        } catch (Exception e) {
            return null;
        }
    }

    static JsonNode visit(EventBooking b) throws Exception {
        String md = b.getMenuDescription();
        return JSON.readTree(md == null || !md.contains("siteVisit") ? "{}" : md).path("siteVisit");
    }
}
