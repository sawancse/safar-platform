package com.safar.services.scheduler;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.BookingReminderRepository;
import com.safar.services.repository.ChefProfileRepository;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.PartnerVendorRepository;
import com.safar.services.scheduler.EventReminderRules.Kind;
import com.safar.services.service.ResilientKafkaService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class EventReminderTest {

    private static final OffsetDateTime SINCE = OffsetDateTime.parse("2026-12-01T00:00:00+05:30");

    private static ZonedDateTime at(String s) {
        return OffsetDateTime.parse(s + ":00+05:30").atZoneSameInstant(UnpaidBookingExpiryJob.IST);
    }

    private static EventBooking paid(String date, String time) {
        return EventBooking.builder().id(UUID.randomUUID()).bookingRef("SF-TEST").customerId(UUID.randomUUID())
                .customerPhone("9000000001").customerName("Ravi \"R\"").status(EventBookingStatus.ADVANCE_PAID)
                .advanceRazorpayPaymentId("pay_1").eventDate(LocalDate.parse(date)).eventTime(time)
                .advanceAmountPaise(100000L).balanceAmountPaise(200000L)
                .createdAt(OffsetDateTime.parse("2026-12-10T10:00:00+05:30")).build();
    }

    private static List<Kind> kinds(EventBooking b, EventBookingVendor a, String now) {
        return EventReminderRules.due(b, a, at(now), SINCE).stream().map(EventReminderRules.Due::kind).toList();
    }

    @Test
    void jobTomorrow_goesOutInTheEveningOnly() {
        EventBooking b = paid("2026-12-26", "19:00");
        assertThat(kinds(b, null, "2026-12-25T17:59")).isEmpty();
        assertThat(kinds(b, null, "2026-12-25T18:00")).containsExactly(Kind.TOMORROW);
        assertThat(kinds(b, null, "2026-12-25T21:00")).isEmpty();
    }

    @Test
    void jobToday_threeHoursBefore_evenEarlyInTheMorning() {
        assertThat(kinds(paid("2026-12-26", "19:00"), null, "2026-12-26T15:59")).isEmpty();
        assertThat(kinds(paid("2026-12-26", "19:00"), null, "2026-12-26T16:00")).containsExactly(Kind.TODAY);
        assertThat(kinds(paid("2026-12-26", "07:00"), null, "2026-12-26T05:00")).containsExactly(Kind.TODAY);
        assertThat(kinds(paid("2026-12-26", "19:00"), null, "2026-12-26T19:30")).isEmpty();
        assertThat(kinds(paid("2026-12-26", ""), null, "2026-12-26T10:00")).as("no start time known").isEmpty();
        EventBooking started = paid("2026-12-26", "19:00");
        started.setJobStartedAt(OffsetDateTime.now());
        assertThat(kinds(started, null, "2026-12-26T17:00")).isEmpty();
    }

    @Test
    void cancelledOrUnpaid_getNoJobReminder() {
        EventBooking b = paid("2026-12-26", "19:00");
        b.setStatus(EventBookingStatus.CANCELLED);
        assertThat(kinds(b, null, "2026-12-25T18:30")).isEmpty();
        EventBooking noMoney = paid("2026-12-26", "19:00");
        noMoney.setAdvanceRazorpayPaymentId(null);
        assertThat(kinds(noMoney, null, "2026-12-25T18:30")).isEmpty();
    }

    @Test
    void vendorReply_halfwayThenTwoHoursBefore() {
        EventBooking b = paid("2026-12-30", "19:00");
        b.setAdvanceRazorpayPaymentId(null);
        b.setStatus(EventBookingStatus.INQUIRY);
        EventBookingVendor a = EventBookingVendor.builder().status(VendorAssignmentStatus.ASSIGNED)
                .assignedAt(at("2026-12-25T08:00").toOffsetDateTime()).respondBy(at("2026-12-25T20:00").toOffsetDateTime()).build();
        assertThat(kinds(b, a, "2026-12-25T13:59")).isEmpty();
        assertThat(kinds(b, a, "2026-12-25T14:00")).containsExactly(Kind.REPLY_1);
        assertThat(kinds(b, a, "2026-12-25T18:00")).containsExactly(Kind.REPLY_2);
        assertThat(kinds(b, a, "2026-12-25T20:00")).isEmpty();
        a.setStatus(VendorAssignmentStatus.CONFIRMED);
        assertThat(kinds(b, a, "2026-12-25T18:00")).isEmpty();
    }

    @Test
    void advance_after2And24Hours_neverAtNight() {
        EventBooking b = paid("2026-12-30", "19:00");
        b.setAdvanceRazorpayPaymentId(null);
        b.setStatus(EventBookingStatus.CONFIRMED);
        b.setConfirmedAt(at("2026-12-25T19:30").toOffsetDateTime());
        assertThat(kinds(b, null, "2026-12-25T20:30")).isEmpty();
        assertThat(kinds(b, null, "2026-12-25T21:30")).isEmpty();
        assertThat(kinds(b, null, "2026-12-26T08:00")).containsExactly(Kind.ADVANCE_1);
        assertThat(kinds(b, null, "2026-12-26T19:30")).containsExactly(Kind.ADVANCE_2);
        assertThat(kinds(b, null, "2026-12-29T10:00")).isEmpty();
    }

    @Test
    void siteVisitTomorrow_andBalance() {
        EventBooking v = paid("2026-12-30", "19:00");
        v.setAdvanceRazorpayPaymentId(null);
        v.setStatus(EventBookingStatus.INQUIRY);
        v.setMenuDescription("{\"siteVisit\":{\"date\":\"2026-12-26\",\"time\":\"11:00\"}}");
        assertThat(kinds(v, null, "2026-12-25T18:10")).containsExactly(Kind.VISIT);

        EventBooking b = paid("2026-12-27", "19:00");
        assertThat(kinds(b, null, "2026-12-25T08:00")).containsExactly(Kind.BALANCE_1);
        b.setBalancePaidAt(OffsetDateTime.now());
        assertThat(kinds(b, null, "2026-12-25T08:00")).isEmpty();
        EventBooking done = paid("2026-12-25", "10:00");
        done.setStatus(EventBookingStatus.COMPLETED);
        done.setCompletedAt(at("2026-12-25T13:00").toOffsetDateTime());
        assertThat(kinds(done, null, "2026-12-25T13:10")).containsExactly(Kind.BALANCE_2);
    }

    @Test
    void oldBookings_onlyGetVisitTomorrowAndToday() {
        EventBooking b = paid("2026-12-27", "19:00");
        b.setCreatedAt(SINCE.minusDays(1));
        assertThat(kinds(b, null, "2026-12-25T09:00")).isEmpty();
        assertThat(kinds(b, null, "2026-12-26T18:30")).containsExactly(Kind.TOMORROW);
        EventBooking fresh = paid("2026-12-27", "19:00");
        assertThat(EventReminderRules.due(fresh, null, at("2026-12-25T09:00"), null)).as("no start date set").isEmpty();
    }

    @Test
    void runningTwice_sendsOnce_withoutPhoneNumbers() {
        EventBooking b = paid("2026-12-26", "19:00");
        EventBookingRepository events = mock(EventBookingRepository.class);
        EventBookingVendorRepository assignments = mock(EventBookingVendorRepository.class);
        PartnerVendorRepository vendors = mock(PartnerVendorRepository.class);
        BookingReminderRepository reminders = mock(BookingReminderRepository.class);
        ResilientKafkaService kafka = mock(ResilientKafkaService.class);
        UUID vendorRow = UUID.randomUUID();
        UUID vendorUser = UUID.randomUUID();
        when(events.findForReminders(any(), any(), any())).thenReturn(List.of(b));
        when(assignments.findFirstByEventBookingIdAndStatusNot(b.getId(), VendorAssignmentStatus.CANCELLED))
                .thenReturn(Optional.of(EventBookingVendor.builder().vendorId(vendorRow).status(VendorAssignmentStatus.CONFIRMED).build()));
        when(vendors.findById(vendorRow)).thenReturn(Optional.of(PartnerVendor.builder().id(vendorRow).userId(vendorUser)
                .businessName("Asha Music").phone("9000000002").build()));
        Set<String> claimed = new HashSet<>();
        when(reminders.claim(any(), any(), any())).thenAnswer(i -> claimed.add("" + i.getArgument(0) + i.getArgument(1) + i.getArgument(2)) ? 1 : 0);
        EventReminderJob job = new EventReminderJob(events, assignments, vendors, mock(ChefProfileRepository.class),
                reminders, kafka, true, "2026-12-01T00:00:00+05:30");

        assertThat(job.run(at("2026-12-25T18:00"))).isEqualTo(1);
        assertThat(job.run(at("2026-12-25T18:10"))).isZero();
        ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
        verify(kafka, times(1)).send(eq("event.booking.reminder"), eq(b.getId().toString()), sent.capture());
        assertThat(sent.getValue()).contains("TOMORROW", "Asha Music", vendorUser.toString()).doesNotContain("90000000");
    }

    @Test
    void switchedOff_readsNothing() {
        EventBookingRepository events = mock(EventBookingRepository.class);
        new EventReminderJob(events, null, null, null, null, null, false, "").run();
        verifyNoInteractions(events);
    }
}
