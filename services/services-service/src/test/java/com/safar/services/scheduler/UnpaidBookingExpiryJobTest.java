package com.safar.services.scheduler;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.service.EventBookingService;
import com.safar.services.service.PaymentClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UnpaidBookingExpiryJobTest {

    @Mock EventBookingRepository eventRepo;
    @Mock EventBookingService eventBookingService;
    @Mock PaymentClient paymentClient;
    @InjectMocks UnpaidBookingExpiryJob job;

    private static EventBooking booking(EventBookingStatus st, LocalDate date, String time) {
        EventBooking b = new EventBooking();
        b.setId(UUID.randomUUID());
        b.setBookingRef("SF-" + st);
        b.setStatus(st);
        b.setEventDate(date);
        b.setEventTime(time);
        return b;
    }

    @Test
    void parsesCommonTimeFormats() {
        assertThat(UnpaidBookingExpiryJob.parseTime("17:00")).isEqualTo(LocalTime.of(17, 0));
        assertThat(UnpaidBookingExpiryJob.parseTime("9:30")).isEqualTo(LocalTime.of(9, 30));
        assertThat(UnpaidBookingExpiryJob.parseTime("17:00:00")).isEqualTo(LocalTime.of(17, 0));
        assertThat(UnpaidBookingExpiryJob.parseTime("5:00 PM")).isEqualTo(LocalTime.of(17, 0));
        assertThat(UnpaidBookingExpiryJob.parseTime("evening")).isEqualTo(LocalTime.MIDNIGHT);
        assertThat(UnpaidBookingExpiryJob.parseTime(null)).isEqualTo(LocalTime.MIDNIGHT);
    }

    @Test
    void startPassedUsesDateAndTimeInIst() {
        ZonedDateTime now = LocalDate.of(2026, 12, 18).atTime(16, 59).atZone(UnpaidBookingExpiryJob.IST);
        assertThat(UnpaidBookingExpiryJob.startPassed(LocalDate.of(2026, 12, 18), "17:00", now)).isFalse();
        assertThat(UnpaidBookingExpiryJob.startPassed(LocalDate.of(2026, 12, 18), "17:00", now.plusMinutes(1))).isTrue();
        assertThat(UnpaidBookingExpiryJob.startPassed(LocalDate.of(2026, 12, 17), "23:00", now)).isTrue();
        assertThat(UnpaidBookingExpiryJob.startPassed(null, "17:00", now)).isFalse();
    }

    @Test
    void expiresPastUnpaidBookingsQuietlyForOldOnes() {
        LocalDate today = ZonedDateTime.now(UnpaidBookingExpiryJob.IST).toLocalDate();
        EventBooking recent = booking(EventBookingStatus.CONFIRMED, today.minusDays(1), "17:00");
        EventBooking old = booking(EventBookingStatus.INQUIRY, today.minusDays(30), "12:00");
        EventBooking later = booking(EventBookingStatus.CONFIRMED, today, "23:59");
        when(eventRepo.findUnpaidDueBy(anyCollection(), eq(today))).thenReturn(List.of(recent, old, later));
        when(paymentClient.bookingsWithCapturedPayment(anyCollection())).thenReturn(Set.of());
        when(eventBookingService.expireUnpaid(any(), anyString(), anyBoolean())).thenReturn(new EventBooking());

        job.expirePastUnpaid();

        verify(eventBookingService).expireUnpaid(eq(recent.getId()),
                eq("Expired: the advance was not paid before the service time"), eq(true));
        verify(eventBookingService).expireUnpaid(eq(old.getId()),
                eq("Expired: the vendor did not accept before the service time"), eq(false));
        // 23:59 today: only expired if the test runs in the last IST minute of the day
        if (ZonedDateTime.now(UnpaidBookingExpiryJob.IST).toLocalTime().isBefore(LocalTime.of(23, 58))) {
            verify(eventBookingService, never()).expireUnpaid(eq(later.getId()), anyString(), anyBoolean());
        }
    }

    @Test
    void leavesBookingWithCapturedPaymentOpen() {
        LocalDate today = ZonedDateTime.now(UnpaidBookingExpiryJob.IST).toLocalDate();
        EventBooking paidNotRecorded = booking(EventBookingStatus.CONFIRMED, today.minusDays(1), "10:00");
        when(eventRepo.findUnpaidDueBy(anyCollection(), any())).thenReturn(List.of(paidNotRecorded));
        when(paymentClient.bookingsWithCapturedPayment(anyCollection())).thenReturn(Set.of(paidNotRecorded.getId()));

        job.expirePastUnpaid();

        verifyNoInteractions(eventBookingService);
    }

    @Test
    void doesNothingWhenPaymentServiceIsDown() {
        LocalDate today = ZonedDateTime.now(UnpaidBookingExpiryJob.IST).toLocalDate();
        when(eventRepo.findUnpaidDueBy(anyCollection(), any()))
                .thenReturn(List.of(booking(EventBookingStatus.CONFIRMED, today.minusDays(1), "10:00")));
        when(paymentClient.bookingsWithCapturedPayment(anyCollection())).thenReturn(null);

        job.expirePastUnpaid();

        verifyNoInteractions(eventBookingService);
    }
}
