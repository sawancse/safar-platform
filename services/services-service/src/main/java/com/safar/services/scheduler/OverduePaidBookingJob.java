package com.safar.services.scheduler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.repository.BookingReminderRepository;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.service.ResilientKafkaService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.safar.services.scheduler.UnpaidBookingExpiryJob.IST;

/**
 * {@link UnpaidBookingExpiryJob} never closes a booking marked as paid, so one that nobody completes or
 * cancels would stay open for ever. This tells our team the day after the job should have ended, then once
 * a week while it is still open. It only alerts: it never changes, cancels or refunds a booking.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OverduePaidBookingJob {

    static final String KIND = "OVERDUE";
    static final Set<EventBookingStatus> PAID_OPEN =
            EnumSet.of(EventBookingStatus.ADVANCE_PAID, EventBookingStatus.IN_PROGRESS);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final LocalTime DAY_START = LocalTime.of(8, 0);
    private static final LocalTime DAY_END = LocalTime.of(21, 0);

    private final EventBookingRepository events;
    private final BookingReminderRepository reminders;
    private final ResilientKafkaService kafka;

    @Scheduled(fixedDelayString = "${services.overdue-paid.check-ms:3600000}", initialDelay = 360000)
    public void run() {
        run(ZonedDateTime.now(IST));
    }

    int run(ZonedDateTime now) {
        LocalTime clock = now.withZoneSameInstant(IST).toLocalTime();
        if (clock.isBefore(DAY_START) || !clock.isBefore(DAY_END)) return 0;
        LocalDate today = now.withZoneSameInstant(IST).toLocalDate();
        int sent = 0;
        for (EventBooking b : events.findByStatusInAndEventDateBefore(PAID_OPEN, today)) {
            try {
                LocalDate alertDay = alertDay(b, today);
                if (alertDay == null || reminders.claim(b.getId(), KIND, alertDay) == 0) continue;
                kafka.send(EventReminderJob.TOPIC, b.getId().toString(), JSON.writeValueAsString(message(b, today)));
                sent++;
            } catch (Exception e) {
                log.warn("Overdue check failed for booking {}: {}", b.getBookingRef(), e.getMessage());
            }
        }
        if (sent > 0) log.info("Told the team about {} paid booking(s) still open after their date", sent);
        return sent;
    }

    /** The alert this booking is on now: the day after its last day, then every 7th day. null = not overdue. */
    static LocalDate alertDay(EventBooking b, LocalDate today) {
        LocalDate last = lastDay(b);
        if (last == null || !today.isAfter(last)) return null;
        LocalDate first = last.plusDays(1);
        return first.plusDays(ChronoUnit.DAYS.between(first, today) / 7 * 7);
    }

    /** Last day of the job: the service date, or later for long jobs and rentals with a pickup date. */
    static LocalDate lastDay(EventBooking b) {
        LocalDate day = b.getEventDate();
        if (day == null) return null;
        LocalDate last = day;
        if (b.getDurationHours() != null && b.getDurationHours() > 0) {
            last = day.atTime(UnpaidBookingExpiryJob.parseTime(b.getEventTime())).plusHours(b.getDurationHours()).toLocalDate();
        }
        try {
            String md = b.getMenuDescription();
            JsonNode pickup = md == null ? null : JSON.readTree(md).path("pickupDate");
            if (pickup != null && pickup.isTextual()) {
                LocalDate p = LocalDate.parse(pickup.asText());
                if (p.isAfter(last)) last = p;
            }
        } catch (Exception ignored) {
            // free text or an odd date: the service date is enough
        }
        return last;
    }

    private static Map<String, Object> message(EventBooking b, LocalDate today) {
        boolean advance = has(b.getAdvanceRazorpayPaymentId());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", KIND);
        m.put("bookingId", b.getId().toString());
        m.put("bookingRef", b.getBookingRef());
        m.put("customerId", "");   // for our team only
        m.put("partnerId", "");
        m.put("status", b.getStatus().name());
        m.put("date", b.getEventDate().format(DAY));
        m.put("daysOver", ChronoUnit.DAYS.between(lastDay(b), today));
        m.put("onlinePayment", advance);
        m.put("cashPayment", b.getAdvanceCashAt() != null);
        m.put("advancePaise", b.getAdvanceAmountPaise() == null ? 0 : b.getAdvanceAmountPaise());
        m.put("depositPaise", b.getDepositPaise() == null ? 0 : b.getDepositPaise());   // part of advancePaise
        m.put("balancePaise", b.getBalancePaidAt() != null || b.getBalanceAmountPaise() == null ? 0 : b.getBalanceAmountPaise());
        return m;
    }

    private static boolean has(String s) {
        return s != null && !s.isBlank();
    }
}
