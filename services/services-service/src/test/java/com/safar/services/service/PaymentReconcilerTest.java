package com.safar.services.service;

import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.ChefBookingStatus;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.repository.ChefBookingRepository;
import com.safar.services.repository.EventBookingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Paid-but-browser-closed bookings get recorded from the webhook's captured payment. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentReconcilerTest {

    @Mock EventBookingRepository eventRepo;
    @Mock ChefBookingRepository chefRepo;
    @Mock EventBookingService eventBookingService;
    @Mock ChefBookingService chefBookingService;
    @Mock PaymentClient paymentClient;
    @Mock CancellationRefundService cancellationRefundService;
    @InjectMocks PaymentReconciler reconciler;

    final OffsetDateTime old = OffsetDateTime.now().minusMinutes(10);

    private EventBooking event(EventBookingStatus status, String advancePay) {
        EventBooking e = EventBooking.builder().id(UUID.randomUUID()).bookingRef("SE-T").status(status)
                .advanceRazorpayPaymentId(advancePay).balanceAmountPaise(5_000L).build();
        when(eventRepo.findById(e.getId())).thenReturn(Optional.of(e));
        return e;
    }

    private void captured(UUID booking, String pay, OffsetDateTime at) {
        when(paymentClient.capturedForBookings(any())).thenReturn(
                List.of(new PaymentClient.Captured(booking, "order_" + pay, pay, 5_000, at)));
    }

    @Test
    void recordsAMissedAdvance() {
        EventBooking e = event(EventBookingStatus.CONFIRMED, null);
        when(eventRepo.findAwaitingPayment(any())).thenReturn(List.of(e));
        when(chefRepo.findAwaitingPayment(any())).thenReturn(List.of());
        captured(e.getId(), "pay_A", old);

        reconciler.reconcile();
        verify(eventBookingService).recordAdvancePayment(any(EventBooking.class), eq("order_pay_A"), eq("pay_A"));
    }

    @Test
    void leavesFreshCapturesToTheCheckoutCallback() {
        EventBooking e = event(EventBookingStatus.CONFIRMED, null);
        when(eventRepo.findAwaitingPayment(any())).thenReturn(List.of(e));
        when(chefRepo.findAwaitingPayment(any())).thenReturn(List.of());
        captured(e.getId(), "pay_A", OffsetDateTime.now().minusSeconds(20));

        reconciler.reconcile();
        verifyNoInteractions(eventBookingService);
    }

    @Test
    void recordsAMissedBalanceButNeverReusesTheAdvancePayment() {
        EventBooking e = event(EventBookingStatus.ADVANCE_PAID, "pay_ADV");
        when(eventRepo.findAwaitingPayment(any())).thenReturn(List.of(e));
        when(chefRepo.findAwaitingPayment(any())).thenReturn(List.of());
        when(paymentClient.capturedForBookings(any())).thenReturn(List.of(
                new PaymentClient.Captured(e.getId(), "order_ADV", "pay_ADV", 5_000, old.minusDays(1)),
                new PaymentClient.Captured(e.getId(), "order_BAL", "pay_BAL", 5_000, old)));

        reconciler.reconcile();
        verify(eventBookingService).recordBalancePayment(any(EventBooking.class), eq("order_BAL"), eq("pay_BAL"));
        verify(eventBookingService, never()).recordAdvancePayment(any(), anyString(), anyString());
    }

    @Test
    void recordsAMissedCookAdvanceAndSkipsARejectedPaymentNextTime() {
        ChefBooking b = ChefBooking.builder().id(UUID.randomUUID()).bookingRef("SC-T").status(ChefBookingStatus.PENDING_PAYMENT).build();
        when(chefRepo.findById(b.getId())).thenReturn(Optional.of(b));
        when(eventRepo.findAwaitingPayment(any())).thenReturn(List.of());
        when(chefRepo.findAwaitingPayment(any())).thenReturn(List.of(b));
        captured(b.getId(), "pay_C", old);
        when(chefBookingService.recordAdvancePayment(any(), anyString(), anyString()))
                .thenThrow(new IllegalArgumentException("We couldn't verify this payment: Payment is less than the amount due"));

        reconciler.reconcile();
        reconciler.reconcile();
        verify(chefBookingService, times(1)).recordAdvancePayment(any(ChefBooking.class), eq("order_pay_C"), eq("pay_C"));
    }

    @Test
    void moneyForACancelledBookingGoesBack_exceptPaymentsAlreadyHandled() {
        EventBooking late = event(EventBookingStatus.CANCELLED, null);
        when(eventRepo.findCancelledSince(any())).thenReturn(List.of(late));
        captured(late.getId(), "pay_LATE", old);
        reconciler.reconcile();
        verify(cancellationRefundService).onPaidAfterCancel(eq(late.getId()), argThat(c -> "pay_LATE".equals(c.razorpayPaymentId())));

        clearInvocations(cancellationRefundService);
        EventBooking known = event(EventBookingStatus.CANCELLED, "pay_KNOWN");
        when(eventRepo.findCancelledSince(any())).thenReturn(List.of(known));
        captured(known.getId(), "pay_KNOWN", old);
        reconciler.reconcile();
        verifyNoInteractions(cancellationRefundService);
    }

    @Test
    void cookBookingPaidAfterItWasCancelled_isSentForRefundOnce() {
        ChefBooking b = ChefBooking.builder().id(UUID.randomUUID())
                .status(com.safar.services.entity.enums.ChefBookingStatus.CANCELLED).razorpayPaymentId("pay_old").build();
        when(chefRepo.findCancelledSince(any())).thenReturn(List.of(b));
        var at = java.time.OffsetDateTime.now().minusMinutes(10);
        var known = new PaymentClient.Captured(b.getId(), "order_old", "pay_old", 100, at);
        var late = new PaymentClient.Captured(b.getId(), "order_late", "pay_late", 100, at);
        when(paymentClient.capturedForBookings(any())).thenReturn(List.of(known, late));
        reconciler.reconcile();
        verify(cancellationRefundService, times(1)).onCookPaidAfterCancel(b.getId(), late);
        verify(cancellationRefundService, never()).onCookPaidAfterCancel(b.getId(), known);
    }
}
