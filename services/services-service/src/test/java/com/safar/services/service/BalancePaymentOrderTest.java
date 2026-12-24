package com.safar.services.service;

import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.ChefBookingStatus;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.repository.ChefBookingRepository;
import com.safar.services.repository.EventBookingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** The balance can only be paid once the vendor has accepted and the advance is paid. */
@ExtendWith(MockitoExtension.class)
class BalancePaymentOrderTest {

    @Mock EventBookingRepository eventRepo;
    @Mock ChefBookingRepository bookingRepo;
    @Mock PaymentClient paymentClient;
    @InjectMocks EventBookingService events;
    @InjectMocks ChefBookingService cooks;

    private EventBooking event(EventBookingStatus status, long advance) {
        return EventBooking.builder().id(UUID.randomUUID()).status(status)
                .advanceAmountPaise(advance).balanceAmountPaise(27_000L).build();
    }

    @ParameterizedTest
    @EnumSource(value = EventBookingStatus.class, names = {"INQUIRY", "QUOTED", "CONFIRMED"})
    void refusesTheBalanceBeforeTheAdvance(EventBookingStatus status) {
        EventBooking e = event(status, 3_000L);
        assertThatThrownBy(() -> events.recordBalancePayment(e, "order_1", "pay_1"))
                .hasMessageContaining("advance must be paid");
        assertThat(e.getBalancePaidAt()).isNull();
        verifyNoInteractions(paymentClient, eventRepo);
    }

    @ParameterizedTest
    @EnumSource(value = EventBookingStatus.class, names = {"ADVANCE_PAID", "IN_PROGRESS", "COMPLETED"})
    void recordsTheBalanceAfterTheAdvance(EventBookingStatus status) {
        EventBooking e = event(status, 3_000L);
        when(eventRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        assertThat(events.recordBalancePayment(e, "order_1", "pay_1").getBalancePaidAt()).isNotNull();
        verify(paymentClient).confirmEventPayment(e.getId(), "order_1", "pay_1", 27_000L);
    }

    @Test
    void allowsTheBalanceOnAnAcceptedBookingWithNoAdvance() {
        EventBooking e = event(EventBookingStatus.CONFIRMED, 0L);
        when(eventRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        assertThat(events.recordBalancePayment(e, "order_1", "pay_1").getBalancePaidAt()).isNotNull();
    }

    @Test
    void refusesACookBalanceBeforeTheAdvance() {
        ChefBooking b = ChefBooking.builder().id(UUID.randomUUID()).status(ChefBookingStatus.PENDING_PAYMENT)
                .balanceAmountPaise(27_000L).build();
        assertThatThrownBy(() -> cooks.recordBalancePayment(b, "order_1", "pay_1"))
                .hasMessageContaining("advance must be paid");
        verifyNoInteractions(paymentClient, bookingRepo);
    }
}
