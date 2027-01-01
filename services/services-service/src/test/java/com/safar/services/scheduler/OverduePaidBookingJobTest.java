package com.safar.services.scheduler;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.repository.BookingReminderRepository;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.service.ResilientKafkaService;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OverduePaidBookingJobTest {

    private final EventBookingRepository events = mock(EventBookingRepository.class);
    private final BookingReminderRepository reminders = mock(BookingReminderRepository.class);
    private final ResilientKafkaService kafka = mock(ResilientKafkaService.class);
    private final OverduePaidBookingJob job = new OverduePaidBookingJob(events, reminders, kafka);

    private static EventBooking booking(String date, String time, Integer hours, String json) {
        return EventBooking.builder().id(UUID.randomUUID()).bookingRef("SE-TEST").status(EventBookingStatus.ADVANCE_PAID)
                .eventDate(LocalDate.parse(date)).eventTime(time).durationHours(hours).menuDescription(json)
                .advanceAmountPaise(76700L).balanceAmountPaise(76700L).build();
    }

    private static LocalDate alert(EventBooking b, String today) {
        return OverduePaidBookingJob.alertDay(b, LocalDate.parse(today));
    }

    @Test
    void firstAlertTheDayAfter_thenWeekly() {
        EventBooking b = booking("2026-12-10", "09:00", 4, null);
        assertThat(alert(b, "2026-12-10")).isNull();
        assertThat(alert(b, "2026-12-11")).isEqualTo("2026-12-11");
        assertThat(alert(b, "2026-12-17")).isEqualTo("2026-12-11");
        assertThat(alert(b, "2026-12-18")).isEqualTo("2026-12-18");
    }

    @Test
    void longJobsAndRentalsAreNotOverdueWhileRunning() {
        assertThat(alert(booking("2026-12-10", "09:00", 72, null), "2026-12-13")).isNull();
        assertThat(alert(booking("2026-12-10", "09:00", 24, "{\"pickupDate\":\"2026-12-20\"}"), "2026-12-20")).isNull();
        assertThat(alert(booking("2026-12-10", null, null, "just text"), "2026-12-11")).isEqualTo("2026-12-11");
    }

    @Test
    void sendsOnce_onlyInTheDay_andNeverChangesTheBooking() {
        EventBooking b = booking("2026-12-10", "09:00", 4, null);
        when(events.findByStatusInAndEventDateBefore(any(), any())).thenReturn(List.of(b));
        when(reminders.claim(any(), any(), any())).thenReturn(1, 0);

        assertThat(job.run(ZonedDateTime.parse("2026-12-11T07:59:00+05:30"))).isZero();
        assertThat(job.run(ZonedDateTime.parse("2026-12-11T08:00:00+05:30"))).isEqualTo(1);
        assertThat(job.run(ZonedDateTime.parse("2026-12-11T09:00:00+05:30"))).isZero();
        verify(kafka, times(1)).send(eq("event.booking.reminder"), eq(b.getId().toString()), contains("\"onlinePayment\":false"));
        verify(events, never()).save(any());
        assertThat(b.getStatus()).isEqualTo(EventBookingStatus.ADVANCE_PAID);
    }

    @Test
    void theRefundableDepositIsSentAlong() {
        EventBooking b = booking("2026-12-10", "09:00", 4, null);
        b.setAdvanceAmountPaise(56550L);
        b.setDepositPaise(30000L);
        when(events.findByStatusInAndEventDateBefore(any(), any())).thenReturn(List.of(b));
        when(reminders.claim(any(), any(), any())).thenReturn(1);
        job.run(ZonedDateTime.parse("2026-12-11T08:00:00+05:30"));
        verify(kafka).send(any(), any(), contains("\"advancePaise\":56550,\"depositPaise\":30000"));
    }
}
