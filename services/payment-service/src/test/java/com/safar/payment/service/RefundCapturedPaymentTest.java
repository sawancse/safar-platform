package com.safar.payment.service;

import com.safar.payment.entity.RefundRecord;
import com.safar.payment.entity.enums.RefundStatus;
import com.safar.payment.entity.enums.RefundType;
import com.safar.payment.repository.PaymentRepository;
import com.safar.payment.repository.RefundRecordRepository;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Driver-trip settlement refunds: verified against Razorpay, never "cash", never twice. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RefundCapturedPaymentTest {

    @Mock RefundRecordRepository refundRecordRepo;
    @Mock PaymentRepository paymentRepo;
    @Mock RazorpayGateway razorpayGateway;
    @Mock LedgerService ledgerService;
    @Mock KafkaTemplate<String, String> kafka;
    @InjectMocks RefundService service;

    final UUID booking = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(refundRecordRepo.findByBookingId(booking)).thenReturn(List.of());
        when(paymentRepo.findFirstByBookingIdOrderByCreatedAtDesc(booking)).thenReturn(Optional.empty());
        when(refundRecordRepo.save(any())).thenAnswer(i -> {
            RefundRecord r = i.getArgument(0);
            if (r.getId() == null) r.setId(UUID.randomUUID());
            return r;
        });
    }

    private void payment(String status, String order, long amount, long refunded) throws Exception {
        when(razorpayGateway.fetchPayment("pay_1"))
                .thenReturn(new RazorpayGateway.PaymentInfo("pay_1", status, order, amount, refunded));
    }

    @Test
    void refundsWithinTheRefundableAmount() throws Exception {
        payment("captured", "order_1", 100_000, 0);
        when(razorpayGateway.refund("pay_1", 30_000)).thenReturn("rfnd_1");
        RefundRecord r = service.refundCapturedPayment(booking, "pay_1", "order_1", 30_000, "Trip settlement", RefundType.DRIVER_SETTLEMENT);
        assertThat(r.getStatus()).isEqualTo(RefundStatus.COMPLETED);
        assertThat(r.getGatewayRefundId()).isEqualTo("rfnd_1");
        verify(ledgerService).recordEntry(eq(booking), eq("REFUND"), anyString(), anyString(), eq(30_000L), anyString(), any());
    }

    @Test
    void failsInsteadOfRefundingMoreThanIsLeft() throws Exception {
        payment("captured", "order_1", 100_000, 80_000);
        RefundRecord r = service.refundCapturedPayment(booking, "pay_1", "order_1", 30_000, "x", RefundType.DRIVER_SETTLEMENT);
        assertThat(r.getStatus()).isEqualTo(RefundStatus.FAILED);
        verify(razorpayGateway, never()).refund(anyString(), anyLong());
    }

    @Test
    void failsForAnotherOrdersPaymentOrUncapturedPayment() throws Exception {
        payment("captured", "order_OTHER", 100_000, 0);
        assertThat(service.refundCapturedPayment(booking, "pay_1", "order_1", 10_000, "x", RefundType.DRIVER_SETTLEMENT).getStatus())
                .isEqualTo(RefundStatus.FAILED);
        payment("authorized", "order_1", 100_000, 0);
        assertThat(service.refundCapturedPayment(booking, "pay_1", "order_1", 10_000, "x", RefundType.DRIVER_SETTLEMENT).getStatus())
                .isEqualTo(RefundStatus.FAILED);
        verify(razorpayGateway, never()).refund(anyString(), anyLong());
    }

    @Test
    void noPaymentIdMeansFailedNotCash() throws Exception {
        RefundRecord r = service.refundCapturedPayment(booking, null, null, 10_000, "x", RefundType.DRIVER_SETTLEMENT);
        assertThat(r.getStatus()).isEqualTo(RefundStatus.FAILED);
        assertThat(r.getGatewayRefundId()).isNull();
    }

    @Test
    void idempotentPerBooking() throws Exception {
        RefundRecord done = RefundRecord.builder().id(UUID.randomUUID()).bookingId(booking)
                .refundType(RefundType.DRIVER_SETTLEMENT).status(RefundStatus.COMPLETED).amountPaise(30_000L).build();
        when(refundRecordRepo.findByBookingId(booking)).thenReturn(List.of(done));
        RefundRecord r = service.refundCapturedPayment(booking, "pay_1", "order_1", 30_000, "x", RefundType.DRIVER_SETTLEMENT);
        assertThat(r).isSameAs(done);
        verify(razorpayGateway, never()).fetchPayment(anyString());
        verify(razorpayGateway, never()).refund(anyString(), anyLong());
    }

    @Test
    void cancelledBooking_refundsWhatWasCapturedLessTheDeposit() throws Exception {
        payment("captured", "order_1", 27_000, 0);
        when(razorpayGateway.refund("pay_1", 27_000)).thenReturn("rfnd_2");
        RefundRecord r = service.refundWholePayment(booking, "pay_1", "order_1", 0, "Booking cancelled", RefundType.CANCEL_BALANCE);
        assertThat(r.getStatus()).isEqualTo(RefundStatus.COMPLETED);
        assertThat(r.getAmountPaise()).isEqualTo(27_000);

        payment("captured", "order_1", 600_000, 500_000);   // the 5,000 deposit already went back
        when(razorpayGateway.refund("pay_1", 100_000)).thenReturn("rfnd_3");
        r = service.refundWholePayment(booking, "pay_1", "order_1", 500_000, "Booking cancelled", RefundType.CANCEL_ADVANCE);
        assertThat(r.getStatus()).isEqualTo(RefundStatus.COMPLETED);
        assertThat(r.getAmountPaise()).isEqualTo(100_000);
    }

    @Test
    void cancelledBooking_neverTwiceAndNeverForAnotherOrder() throws Exception {
        payment("refunded", "order_1", 27_000, 27_000);
        assertThat(service.refundWholePayment(booking, "pay_1", "order_1", 0, "x", RefundType.CANCEL_BALANCE).getStatus())
                .isEqualTo(RefundStatus.FAILED);
        payment("captured", "order_other", 27_000, 0);
        assertThat(service.refundWholePayment(booking, "pay_1", "order_1", 0, "x", RefundType.CANCEL_BALANCE).getStatus())
                .isEqualTo(RefundStatus.FAILED);
        RefundRecord done = RefundRecord.builder().id(UUID.randomUUID()).refundType(RefundType.CANCEL_BALANCE)
                .status(RefundStatus.COMPLETED).build();
        when(refundRecordRepo.findByBookingId(booking)).thenReturn(List.of(done));
        assertThat(service.refundWholePayment(booking, "pay_1", "order_1", 0, "x", RefundType.CANCEL_BALANCE)).isSameAs(done);
        verify(razorpayGateway, never()).refund(anyString(), anyLong());
    }
}
