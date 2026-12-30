package com.safar.services.service;

import com.safar.services.dto.ModifyChefBookingRequest;
import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.ChefMenu;
import com.safar.services.entity.enums.ChefBookingStatus;
import com.safar.services.privacy.ContactAccess;
import com.safar.services.repository.ChefBookingRepository;
import com.safar.services.repository.ChefMenuRepository;
import com.safar.services.repository.ChefProfileRepository;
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
class CookCashPaymentTest {

    @Mock ChefBookingRepository bookingRepo;
    @Mock ChefMenuRepository menuRepo;
    @Mock ChefProfileRepository chefProfileRepo;
    @Mock PaymentClient paymentClient;
    @Mock KafkaTemplate<String, String> kafka;
    @Mock CancellationRefundService cancellationRefunds;
    @Mock CookVendorService cookVendors;
    @Mock CookHomeJobs homeJobs;
    @InjectMocks ChefBookingService service;

    private final UUID admin = UUID.randomUUID();
    private final UUID customer = UUID.randomUUID();
    private final ChefBooking b = ChefBooking.builder().id(UUID.randomUUID()).bookingRef("SC-TEST").customerId(customer)
            .status(ChefBookingStatus.PENDING_PAYMENT).totalAmountPaise(100_000L).advanceAmountPaise(10_000L)
            .balanceAmountPaise(90_000L).build();

    @BeforeEach
    void setUp() {
        when(bookingRepo.findById(b.getId())).thenReturn(Optional.of(b));
        when(bookingRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        when(paymentClient.bookingsWithCapturedPayment(any())).thenReturn(Set.of());
    }

    @Test
    void advanceInCash_thenBalanceInCash() {
        service.recordCashPayment(admin, b.getId(), false, null);
        assertThat(b.getStatus()).isEqualTo(ChefBookingStatus.PENDING);
        assertThat(b.getPaymentStatus()).isEqualTo("ADVANCE_PAID");
        assertThat(b.getAdvancePaidPaise()).isEqualTo(10_000L);
        assertThat(b.getBalancePaidAt()).isNull();
        assertThat(ContactAccess.isOpen(b)).isTrue();
        verify(homeJobs).send("chef.booking.payment.confirmed", b);

        service.recordCashPayment(admin, b.getId(), true, "receipt 7");
        assertThat(b.getPaymentStatus()).isEqualTo("PAID");
        assertThat(CashPayment.paidPaise(b)).isEqualTo(100_000L);
        assertThat(b.getCashNote()).isEqualTo("receipt 7");
        verifyNoMoreInteractions(kafka);
        assertThatThrownBy(() -> service.recordCashPayment(admin, b.getId(), true, null)).hasMessageContaining("Nothing is due");
    }

    @Test
    void keepsAnOnlineAdvance_andRefusesAnUnrecordedOne() {
        b.setStatus(ChefBookingStatus.CONFIRMED);
        b.setRazorpayPaymentId("pay_1");
        b.setAdvancePaidPaise(10_000L);
        PaymentClient.Captured c = mock(PaymentClient.Captured.class);
        when(c.razorpayPaymentId()).thenReturn("pay_1", "pay_2");
        when(paymentClient.bookingsWithCapturedPayment(any())).thenReturn(Set.of(b.getId()));
        when(paymentClient.capturedForBookings(any())).thenReturn(List.of(c));
        service.recordCashPayment(admin, b.getId(), true, null);
        assertThat(b.getAdvanceCashAt()).isNull();
        assertThat(CashPayment.paidPaise(b)).isEqualTo(90_000L);
        assertThat(b.getStatus()).isEqualTo(ChefBookingStatus.CONFIRMED);

        b.setBalancePaidAt(null);
        assertThatThrownBy(() -> service.recordCashPayment(admin, b.getId(), true, null)).hasMessageContaining("paid online");
    }

    @Test
    void cancellingCash_promisesNoRefund_andTellsTheTeam() {
        service.recordCashPayment(admin, b.getId(), true, null);
        service.cancelBooking(customer, b.getId(), "test");
        assertThat(b.getPaymentStatus()).isEqualTo("PAID");
        verify(homeJobs).send(eq("chef.booking.cancelled"), any(), any(), eq(0L));
        verify(kafka).send(eq("event.booking.reminder"), anyString(), contains("\"cashPaise\":100000"));
        assertThatThrownBy(() -> service.recordCashPayment(admin, b.getId(), true, null)).hasMessageContaining("closed");
    }

    @Test
    void cancellingAnOnlineAdvance_stillRefundsIt() {
        b.setStatus(ChefBookingStatus.PENDING);
        b.setPaymentStatus("ADVANCE_PAID");
        b.setRazorpayPaymentId("pay_1");
        service.adminCancelBooking(b.getId(), "test");
        assertThat(b.getPaymentStatus()).isEqualTo("REFUND_INITIATED");
        verify(cancellationRefunds).onCookCancelled(b, false);
        verify(homeJobs).send(eq("chef.booking.cancelled"), any(), any(), eq(10000L));
        verify(kafka, never()).send(eq("event.booking.reminder"), anyString(), anyString());
    }

    @Test
    void cancelling_refundsEverythingPaidOnline_alsoWhileAnExtraIsDue() {
        b.setStatus(ChefBookingStatus.CONFIRMED);
        b.setRazorpayPaymentId("pay_1");
        b.setAdvancePaidPaise(8_000L);   // the price went up later, the advance is now 10,000
        b.setPaymentStatus("ADDITIONAL_PAYMENT_REQUIRED");
        service.cancelBooking(customer, b.getId(), "test");
        assertThat(b.getPaymentStatus()).isEqualTo("REFUND_INITIATED");
        verify(homeJobs).send(eq("chef.booking.cancelled"), any(), any(), eq(8000L));

        b.setStatus(ChefBookingStatus.CONFIRMED);
        b.setBalanceAmountPaise(92_000L);
        b.setBalanceRazorpayPaymentId("pay_2");
        b.setPaymentStatus("PAID");
        service.adminCancelBooking(b.getId(), "test");
        verify(homeJobs).send(eq("chef.booking.cancelled"), any(), any(), eq(100000L));
        verify(cancellationRefunds, times(2)).onCookCancelled(b, false);
    }

    @Test
    void aCustomerCancellingAStartedJob_getsOnlyTheAdvanceBackAutomatically() {
        b.setStatus(ChefBookingStatus.IN_PROGRESS);
        b.setRazorpayPaymentId("pay_1");
        b.setAdvancePaidPaise(10_000L);
        b.setBalanceRazorpayPaymentId("pay_2");
        service.cancelBooking(customer, b.getId(), "test");
        verify(cancellationRefunds).onCookCancelled(b, true);
        verify(homeJobs).send(eq("chef.booking.cancelled"), any(), any(), eq(10000L));
    }

    @Test
    void aFullyPaidBooking_cannotChangePrice() {
        service.recordCashPayment(admin, b.getId(), true, null);
        UUID menu = UUID.randomUUID();
        ChefMenu m = mock(ChefMenu.class);
        when(m.getPricePerPlatePaise()).thenReturn(50_000L);
        b.setChefId(UUID.randomUUID());
        when(m.getChefId()).thenReturn(b.getChefId());
        when(menuRepo.findById(menu)).thenReturn(Optional.of(m));
        ModifyChefBookingRequest req = mock(ModifyChefBookingRequest.class);
        when(req.menuId()).thenReturn(menu);
        when(req.guestsCount()).thenReturn(5);
        when(req.numberOfMeals()).thenReturn(1);
        assertThatThrownBy(() -> service.modifyBooking(customer, b.getId(), req)).hasMessageContaining("fully paid");
    }
}
