package com.safar.services.service;

import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.ChefBookingStatus;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.service.PaymentTimeline.Step;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentTimelineTest {

    private static final OffsetDateTime T1 = OffsetDateTime.parse("2026-12-30T09:09:19+05:30");
    private static final OffsetDateTime T2 = OffsetDateTime.parse("2027-01-01T14:16:09+05:30");
    private static final OffsetDateTime T3 = OffsetDateTime.parse("2027-01-01T15:15:38+05:30");

    private static EventBooking rental(EventBookingStatus st) {
        return EventBooking.builder().id(UUID.randomUUID()).status(st).totalAmountPaise(53100L).advanceAmountPaise(56550L)
                .balanceAmountPaise(26550L).depositPaise(30000L).depositStatus("UNPAID").build();
    }

    @Test
    void rentalPaid_withAFailedDepositRefund() {
        EventBooking b = rental(EventBookingStatus.IN_PROGRESS);
        b.setAdvanceRazorpayPaymentId("pay_1");
        b.setBalanceRazorpayPaymentId("pay_2");
        b.setBalancePaidAt(T2);
        b.setDepositStatus("REFUND_FAILED");
        b.setDepositKeptPaise(0L);
        b.setDepositRefundPaise(30000L);
        b.setDepositRefundRequestedAt(T3);
        var captured = List.of(new PaymentClient.Captured(b.getId(), "o2", "pay_2", 26550, T2),
                new PaymentClient.Captured(b.getId(), "o1", "pay_1", 56550, T1));
        assertThat(PaymentTimeline.of(b, captured)).containsExactly(
                new Step("ADVANCE", "PAID", 56550, T1, "ONLINE", 30000),
                new Step("BALANCE", "PAID", 26550, T2, "ONLINE", 0),
                new Step("DEPOSIT_REFUND", "DELAYED", 30000, T3, null, 0));
        // payment-service down: everything but the time still shows
        assertThat(PaymentTimeline.of(b, List.of()).get(0)).isEqualTo(new Step("ADVANCE", "PAID", 56550, null, "ONLINE", 30000));
    }

    @Test
    void damageKept_andTheRestRefunded() {
        EventBooking b = rental(EventBookingStatus.COMPLETED);
        b.setAdvanceRazorpayPaymentId("pay_1");
        b.setDepositStatus("REFUNDED");
        b.setDepositKeptPaise(5000L);
        b.setDepositReturnedAt(T2);
        b.setDepositRefundPaise(25000L);
        b.setDepositRefundedAt(T3);
        assertThat(PaymentTimeline.of(b, List.of())).contains(new Step("DEPOSIT_KEPT", "DONE", 5000, T2, null, 0),
                new Step("DEPOSIT_REFUND", "DONE", 25000, T3, null, 0), new Step("BALANCE", "DUE", 26550, null, null, 0));
    }

    @Test
    void depositStillWithUs_saysSo() {
        EventBooking b = rental(EventBookingStatus.ADVANCE_PAID);
        b.setDepositStatus("HELD");
        assertThat(PaymentTimeline.of(b, List.of())).contains(new Step("DEPOSIT_REFUND", "LATER", 30000, null, null, 0));
        b.setDepositStatus("CLAIMED");
        assertThat(PaymentTimeline.of(b, List.of())).contains(new Step("DEPOSIT_REFUND", "ON_HOLD", 30000, null, null, 0));
    }

    @Test
    void beforePaying_nothingIsShownAsPaid() {
        assertThat(PaymentTimeline.of(rental(EventBookingStatus.INQUIRY), List.of())).isEmpty();
        assertThat(PaymentTimeline.of(rental(EventBookingStatus.CONFIRMED), List.of())).extracting(Step::state).containsExactly("DUE", "LATER");
        assertThat(PaymentTimeline.of(rental(EventBookingStatus.CANCELLED), List.of())).isEmpty();
    }

    @Test
    void cashIsNamed_andAnOldRowWithoutAPaymentIdHasNoInventedDate() {
        EventBooking b = rental(EventBookingStatus.ADVANCE_PAID);
        b.setDepositPaise(null);
        assertThat(PaymentTimeline.of(b, List.of()).get(0)).isEqualTo(new Step("ADVANCE", "PAID", 56550, null, null, 0));
        b.setAdvanceCashAt(T1);
        assertThat(PaymentTimeline.of(b, List.of()).get(0)).isEqualTo(new Step("ADVANCE", "PAID", 56550, T1, "CASH", 0));
    }

    @Test
    void cookBooking_showsWhatWasPaid_notTheChangedAdvance() {
        ChefBooking b = new ChefBooking();
        b.setStatus(ChefBookingStatus.CONFIRMED);
        b.setRazorpayPaymentId("pay_1");
        b.setAdvancePaidPaise(5000L);
        b.setAdvanceAmountPaise(9000L);
        b.setBalanceAmountPaise(85000L);
        assertThat(PaymentTimeline.of(b, List.of())).containsExactly(new Step("ADVANCE", "PAID", 5000, null, "ONLINE", 0),
                new Step("BALANCE", "DUE", 85000, null, null, 0));
    }
}
