package com.safar.services.service;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.privacy.ContactAccess;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CashPaymentTest {

    private static EventBooking booking(EventBookingStatus st) {
        return EventBooking.builder().bookingRef("SE-TEST").status(st).advanceAmountPaise(76700L).balanceAmountPaise(76700L).build();
    }

    @Test
    void recordsTheAdvanceOrEverythingDue() {
        assertThat(CashPayment.due(booking(EventBookingStatus.CONFIRMED), false)).isEqualTo(new CashPayment.Due(true, false));
        assertThat(CashPayment.due(booking(EventBookingStatus.CONFIRMED), true)).isEqualTo(new CashPayment.Due(true, true));
    }

    @Test
    void neverReplacesAnOnlinePayment() {
        EventBooking b = booking(EventBookingStatus.ADVANCE_PAID);
        b.setAdvanceRazorpayPaymentId("pay_1");
        assertThat(CashPayment.due(b, true)).isEqualTo(new CashPayment.Due(false, true));
        assertThatThrownBy(() -> CashPayment.due(b, false)).hasMessageContaining("already paid");
        b.setBalancePaidAt(OffsetDateTime.now());
        assertThatThrownBy(() -> CashPayment.due(b, true)).hasMessageContaining("Nothing is due");
    }

    @Test
    void refusedWhenNotConfirmed_cancelled_depositOrOpenDriverBill() {
        assertThatThrownBy(() -> CashPayment.due(booking(EventBookingStatus.INQUIRY), true)).hasMessageContaining("confirmed");
        assertThatThrownBy(() -> CashPayment.due(booking(EventBookingStatus.CANCELLED), true)).hasMessageContaining("cancelled");
        EventBooking deposit = booking(EventBookingStatus.CONFIRMED);
        deposit.setDepositPaise(50000L);
        assertThatThrownBy(() -> CashPayment.due(deposit, false)).hasMessageContaining("deposit");
        EventBooking trip = booking(EventBookingStatus.CONFIRMED);
        trip.setMenuDescription("{\"partnerQuote\":true}");
        assertThatThrownBy(() -> CashPayment.due(trip, true)).hasMessageContaining("final bill");
        assertThat(CashPayment.due(trip, false).advance()).isTrue();
    }

    @Test
    void cashCountsAsPaid_andOpensContact() {
        EventBooking b = booking(EventBookingStatus.ADVANCE_PAID);
        assertThat(ContactAccess.isOpen(b)).isFalse();
        b.setAdvanceCashAt(OffsetDateTime.now());
        assertThat(CashPayment.advancePaid(b)).isTrue();
        assertThat(ContactAccess.isOpen(b)).isTrue();
        assertThat(CashPayment.paidPaise(b)).isEqualTo(76700L);
    }
}
