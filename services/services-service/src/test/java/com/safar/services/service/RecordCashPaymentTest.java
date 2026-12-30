package com.safar.services.service;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RecordCashPaymentTest {

    @Mock EventBookingRepository eventRepo;
    @Mock EventBookingVendorRepository eventBookingVendorRepo;
    @Mock PaymentClient paymentClient;
    @Mock KafkaTemplate<String, String> kafka;
    @Mock CookVendorService cookVendors;
    @InjectMocks EventBookingService service;

    private final UUID admin = UUID.randomUUID();
    private final EventBooking b = EventBooking.builder().id(UUID.randomUUID()).bookingRef("SE-TEST")
            .status(EventBookingStatus.CONFIRMED).advanceAmountPaise(76700L).balanceAmountPaise(76700L).build();

    @BeforeEach
    void setUp() {
        when(eventRepo.findById(b.getId())).thenReturn(Optional.of(b));
        when(eventRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        when(paymentClient.bookingsWithCapturedPayment(any())).thenReturn(Set.of());
    }

    @Test
    void fullCash_booksTheJobAndTellsPeopleOnce() {
        service.recordCashPayment(admin, b.getId(), true, "  receipt 12 ");
        assertThat(b.getStatus()).isEqualTo(EventBookingStatus.ADVANCE_PAID);
        assertThat(b.getAdvanceCashAt()).isNotNull();
        assertThat(b.getBalanceCashAt()).isNotNull();
        assertThat(b.getBalancePaidAt()).isNotNull();
        assertThat(b.getStartJobOtp()).hasSize(4);
        assertThat(b.getCashRecordedBy()).isEqualTo(admin);
        assertThat(b.getCashNote()).isEqualTo("receipt 12");
        assertThat(b.getAdvanceRazorpayPaymentId()).isNull();
        verify(kafka).send(eq("event.booking.advance.paid"), anyString(), anyString());
        assertThatThrownBy(() -> service.recordCashPayment(admin, b.getId(), true, null)).hasMessageContaining("Nothing is due");
    }

    @Test
    void aFinishedBooking_isOnlyMarked_withoutMessages() {
        b.setStatus(EventBookingStatus.COMPLETED);
        service.recordCashPayment(admin, b.getId(), true, null);
        assertThat(b.getStatus()).isEqualTo(EventBookingStatus.COMPLETED);
        assertThat(CashPayment.paidPaise(b)).isEqualTo(153400L);
        verifyNoInteractions(kafka);
    }

    @Test
    void refusedWhenPaidOnlineOrPaymentsCannotBeChecked() {
        when(paymentClient.bookingsWithCapturedPayment(any())).thenReturn(null);
        assertThatThrownBy(() -> service.recordCashPayment(admin, b.getId(), true, null)).hasMessageContaining("try again");
        PaymentClient.Captured paid = mock(PaymentClient.Captured.class);
        when(paid.razorpayPaymentId()).thenReturn("pay_new");
        when(paymentClient.bookingsWithCapturedPayment(any())).thenReturn(Set.of(b.getId()));
        when(paymentClient.capturedForBookings(any())).thenReturn(List.of(paid));
        assertThatThrownBy(() -> service.recordCashPayment(admin, b.getId(), true, null)).hasMessageContaining("paid online");
        verify(eventRepo, never()).save(any());
        assertThat(b.getAdvanceCashAt()).isNull();
    }

    @Test
    void cancellingACashBooking_tellsTheTeamToSettleIt() {
        service.recordCashPayment(admin, b.getId(), false, null);
        service.adminCancelEvent(b.getId(), "test");
        verify(kafka).send(eq("event.booking.reminder"), anyString(), contains("\"cashPaise\":76700"));
    }
}
