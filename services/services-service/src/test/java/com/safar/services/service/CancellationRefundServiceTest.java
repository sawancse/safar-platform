package com.safar.services.service;

import com.safar.services.entity.CancellationRefund;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.repository.CancellationRefundRepository;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.service.CancellationRefundService.By;
import com.safar.services.service.CancellationRefundService.Decision;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.*;

import static com.safar.services.entity.enums.EventBookingStatus.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CancellationRefundServiceTest {

    @Mock CancellationRefundRepository refundRepo;
    @Mock EventBookingRepository eventRepo;
    @Mock com.safar.services.repository.ChefBookingRepository chefRepo;
    @Mock KafkaTemplate<String, String> kafka;
    @Mock EventBookingService eventBookingService;
    @InjectMocks CancellationRefundService service;

    static final OffsetDateTime NOW = OffsetDateTime.now();
    static final Decision ALL = new Decision(true, true), BALANCE_ONLY = new Decision(false, true), NONE = new Decision(false, false);
    final Map<String, CancellationRefund> db = new HashMap<>();

    @BeforeEach
    void setUp() {
        when(refundRepo.save(any())).thenAnswer(i -> { CancellationRefund r = i.getArgument(0); db.put(r.getKind(), r); return r; });
        when(refundRepo.findByBookingIdAndKind(any(), any())).thenAnswer(i -> Optional.ofNullable(db.get((String) i.getArgument(1))));
        when(refundRepo.findByStatusIn(any())).thenAnswer(i ->
                db.values().stream().filter(r -> ((Collection<?>) i.getArgument(0)).contains(r.getStatus())).toList());
    }

    private static EventBooking booking(int hoursAgo) {
        return EventBooking.builder().id(UUID.randomUUID()).bookingRef("SF-TEST0002").status(ADVANCE_PAID)
                .createdAt(NOW.minusHours(hoursAgo)).eventDate(LocalDate.now().plusDays(5)).eventTime("09:00")
                .advanceRazorpayPaymentId("pay_a").advanceRazorpayOrderId("order_a").build();
    }

    private static Decision customer(EventBooking b, EventBookingStatus before) {
        return CancellationRefundService.decide(b, before, By.CUSTOMER, NOW);
    }

    @Test
    void customer_followsThePublishedRules() {
        assertEquals(ALL, customer(booking(11), ADVANCE_PAID));
        assertEquals(BALANCE_ONLY, customer(booking(13), ADVANCE_PAID));
        assertEquals(ALL, customer(booking(100), INQUIRY));   // the partner never accepted
        assertEquals(ALL, customer(booking(100), QUOTED));

        EventBooking cake = booking(7);
        cake.setMenuDescription("{\"type\":\"DESIGNER_CAKE\"}");
        assertEquals(BALANCE_ONLY, customer(cake, ADVANCE_PAID));
        cake.setCreatedAt(NOW.minusHours(5));
        assertEquals(ALL, customer(cake, ADVANCE_PAID));
    }

    @Test
    void customer_nothingAutomaticOnceTheServiceTimeCameOrTheJobStarted() {
        EventBooking past = booking(2);
        past.setEventDate(LocalDate.now().minusDays(1));
        assertEquals(NONE, customer(past, ADVANCE_PAID));
        EventBooking started = booking(2);
        started.setJobStartedAt(NOW.minusMinutes(5));
        assertEquals(NONE, customer(started, IN_PROGRESS));
        assertEquals(ALL, CancellationRefundService.decide(started, IN_PROGRESS, By.PARTNER_OR_PLATFORM, NOW));
    }

    /** SF-WNMR652Z: 270 paid as "balance" on an open request, the advance never paid. */
    @Test
    void balancePaidOnAnOpenRequest_goesBackWhole() {
        EventBooking b = booking(200);
        b.setAdvanceRazorpayPaymentId(null);
        b.setBalanceRazorpayPaymentId("pay_b");
        b.setBalanceRazorpayOrderId("order_b");
        service.onCancelled(b, INQUIRY, By.CUSTOMER);
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(kafka, times(1)).send(eq("event.booking.refund.requested"), eq(b.getId().toString()), json.capture());
        assertTrue(json.getValue().contains("\"type\":\"CANCEL_BALANCE\"") && json.getValue().contains("pay_b")
                && json.getValue().contains("order_b") && json.getValue().contains("\"keepPaise\":0"), json.getValue());
    }

    @Test
    void unpaidBookingAsksForNothing_andARepeatDoesNotAskTwice() {
        EventBooking unpaid = booking(1);
        unpaid.setAdvanceRazorpayPaymentId(null);
        service.onCancelled(unpaid, CONFIRMED, By.CUSTOMER);
        verifyNoInteractions(kafka);
        EventBooking b = booking(1);
        service.onCancelled(b, ADVANCE_PAID, By.CUSTOMER);
        service.onCancelled(b, ADVANCE_PAID, By.CUSTOMER);
        verify(kafka, times(1)).send(anyString(), anyString(), anyString());
    }

    @Test
    void depositIsLeftToTheDepositRefund() {
        EventBooking b = booking(1);
        b.setDepositPaise(500_000L);
        service.onCancelled(b, ADVANCE_PAID, By.PARTNER_OR_PLATFORM);
        verify(kafka).send(anyString(), anyString(), contains("\"keepPaise\":500000"));
    }

    @Test
    void resultIsRecordedAndTheCustomerIsToldOnce() {
        EventBooking b = booking(1);
        when(eventRepo.findById(b.getId())).thenReturn(Optional.of(b));
        service.onCancelled(b, ADVANCE_PAID, By.CUSTOMER);
        String ok = "{\"bookingId\":\"" + b.getId() + "\",\"type\":\"CANCEL_ADVANCE\",\"status\":\"PROCESSED\",\"amountPaise\":27000}";
        service.onRefundResult(ok.replace("PROCESSED", "FAILED"));
        verify(kafka).send(eq("refund.failed"), anyString(), contains("Advance refund of a cancelled booking\",\"amountPaise\":27000,\"tries\":1"));
        db.get("CANCEL_ADVANCE").setStatus("REQUESTED");
        service.onRefundResult(ok.replace("CANCEL_ADVANCE", "DEPOSIT_REFUND"));   // somebody else's answer
        assertEquals("REQUESTED", db.get("CANCEL_ADVANCE").getStatus());
        service.onRefundResult(ok);
        service.onRefundResult(ok);
        service.onRefundResult(ok.replace("PROCESSED", "FAILED"));   // a late failure must not undo it
        assertEquals("PROCESSED", db.get("CANCEL_ADVANCE").getStatus());
        verify(eventBookingService, times(1)).publishRefunded(b, 27000L);
        verify(kafka, times(1)).send(eq("refund.failed"), anyString(), anyString());
    }

    @Test
    void failedRefundIsRetriedAFewTimesThenLeftForAnAdmin() {
        EventBooking b = booking(1);
        service.onCancelled(b, ADVANCE_PAID, By.CUSTOMER);
        CancellationRefund r = db.get("CANCEL_ADVANCE");
        service.sweep();   // too soon
        assertEquals(1, r.getAttempts());
        for (int i = 0; i < 6; i++) {
            r.setStatus("FAILED");
            r.setRequestedAt(NOW.minusHours(1));
            service.sweep();
        }
        assertEquals(3, r.getAttempts());
        when(refundRepo.findByBookingId(b.getId())).thenReturn(List.of(r));
        service.adminRetry(b.getId());
        assertEquals(4, r.getAttempts());
    }

    @Test
    void readsBookingTimes() {
        assertEquals(LocalTime.of(9, 0), BookingTime.parse("9:00"));
        assertEquals(LocalTime.of(22, 0), BookingTime.parse("10:00 PM"));
        assertEquals(LocalTime.of(9, 30), BookingTime.parse("09:30:00"));
        assertEquals(LocalTime.MIDNIGHT, BookingTime.parse("evening"));
    }

    @Test
    void cookBooking_bothOnlinePaymentsGoBack_andItIsMarkedRefundedWhenBothAreDone() {
        UUID id = UUID.randomUUID();
        var b = com.safar.services.entity.ChefBooking.builder().id(id).bookingRef("SC-1").paymentStatus("REFUND_INITIATED")
                .razorpayPaymentId("pay_1").razorpayOrderId("order_1")
                .balanceRazorpayPaymentId("pay_2").balanceRazorpayOrderId("order_2").build();
        java.util.Map<String, com.safar.services.entity.CancellationRefund> rows = new java.util.LinkedHashMap<>();
        org.mockito.Mockito.lenient().doAnswer(i -> {
            com.safar.services.entity.CancellationRefund r = i.getArgument(0);
            rows.put(r.getKind(), r);
            return r;
        }).when(refundRepo).save(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.lenient().when(refundRepo.findByBookingIdAndKind(org.mockito.ArgumentMatchers.eq(id), org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(i -> java.util.Optional.ofNullable(rows.get(i.<String>getArgument(1))));
        org.mockito.Mockito.lenient().when(refundRepo.findByBookingId(id)).thenAnswer(i -> java.util.List.copyOf(rows.values()));
        org.mockito.Mockito.lenient().when(chefRepo.findById(id)).thenReturn(java.util.Optional.of(b));

        service.onCookCancelled(b, false);
        service.onCookCancelled(b, false);   // a repeat asks for nothing more
        for (String p : new String[]{"pay_1", "pay_2"}) {
            org.mockito.Mockito.verify(kafka).send(org.mockito.ArgumentMatchers.eq("event.booking.refund.requested"),
                    org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.contains(p));
        }
        String done = "{\"bookingId\":\"" + id + "\",\"status\":\"PROCESSED\",\"amountPaise\":5,\"type\":\"";
        service.onRefundResult(done + "CANCEL_ADVANCE\"}");
        org.assertj.core.api.Assertions.assertThat(b.getPaymentStatus()).isEqualTo("REFUND_INITIATED");
        service.onRefundResult(done + "CANCEL_BALANCE\"}");
        org.assertj.core.api.Assertions.assertThat(b.getPaymentStatus()).isEqualTo("REFUNDED");
    }

    @Test
    void cookBooking_paidJustAfterTheTwoHourLimit_isRefunded() {
        UUID id = UUID.randomUUID();
        var b = com.safar.services.entity.ChefBooking.builder().id(id).bookingRef("SC-2")
                .status(com.safar.services.entity.enums.ChefBookingStatus.CANCELLED).build();
        org.mockito.Mockito.lenient().when(chefRepo.findById(id)).thenReturn(java.util.Optional.of(b));
        var late = new PaymentClient.Captured(id, "order_9", "pay_9", 100, java.time.OffsetDateTime.now());
        service.onCookPaidAfterCancel(id, late);
        service.onCookPaidAfterCancel(id, late);
        org.assertj.core.api.Assertions.assertThat(b.getPaymentStatus()).isEqualTo("REFUND_INITIATED");
        org.mockito.Mockito.verify(kafka, org.mockito.Mockito.times(1)).send(
                org.mockito.ArgumentMatchers.eq("event.booking.refund.requested"),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.contains("pay_9"));

        b.setStatus(com.safar.services.entity.enums.ChefBookingStatus.PENDING);
        service.onCookPaidAfterCancel(id, new PaymentClient.Captured(id, "o", "pay_10", 100, null));
        org.assertj.core.api.Assertions.assertThat(b.getBalanceRazorpayPaymentId()).isNull();
    }
}
