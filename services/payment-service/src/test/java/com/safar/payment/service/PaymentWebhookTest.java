package com.safar.payment.service;

import com.safar.payment.entity.Payment;
import com.safar.payment.entity.enums.PaymentStatus;
import com.safar.payment.repository.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Razorpay repeats and reorders webhooks: they must never undo what already happened. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentWebhookTest {

    @Mock PaymentRepository paymentRepo;
    @Mock RazorpayGateway razorpayGateway;
    @Mock KafkaTemplate<String, String> kafka;
    @InjectMocks BookingPaymentService service;

    final UUID booking = UUID.randomUUID();

    @BeforeEach
    void signatureIsValid() {
        when(razorpayGateway.verifyWebhookSignature(any(), any(), any())).thenReturn(true);
    }

    private Payment order(PaymentStatus status, OffsetDateTime capturedAt) {
        Payment p = Payment.builder().id(UUID.randomUUID()).bookingId(booking).razorpayOrderId("order_1")
                .razorpayPaymentId("pay_1").amountPaise(500L).status(status).capturedAt(capturedAt).build();
        when(paymentRepo.findByRazorpayOrderId("order_1")).thenReturn(Optional.of(p));
        return p;
    }

    private void webhook(String event) {
        service.handlePaymentWebhook("{\"event\":\"" + event + "\",\"payload\":{\"payment\":{\"entity\":"
                + "{\"id\":\"pay_1\",\"order_id\":\"order_1\",\"amount\":500}},"
                + "\"payment_link\":{\"entity\":{\"notes\":{\"bookingId\":\"" + booking + "\"}}}}}", "sig");
    }

    @Test
    void repeatedCapture_keepsTheRefundAndTheFirstTime() {
        OffsetDateTime first = OffsetDateTime.now().minusDays(1);
        Payment p = order(PaymentStatus.REFUNDED, first);
        webhook("payment.captured");
        assertThat(p.getStatus()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(p.getCapturedAt()).isEqualTo(first);
    }

    @Test
    void lateFailureOfAnEarlierAttempt_doesNotUndoThePayment() {
        Payment p = order(PaymentStatus.CAPTURED, OffsetDateTime.now());
        webhook("payment.failed");
        assertThat(p.getStatus()).isEqualTo(PaymentStatus.CAPTURED);
        verify(kafka, never()).send(eq("payment.failed"), anyString());
        order(PaymentStatus.CREATED, null);
        webhook("payment.failed");
        verify(kafka).send("payment.failed", booking.toString());
    }

    @Test
    void paymentLink_isRecordedOnce_soItCanBeRefunded() {
        when(paymentRepo.findByRazorpayOrderId("order_1")).thenReturn(Optional.empty());
        webhook("payment_link.paid");
        verify(paymentRepo).save(argThat(p -> booking.equals(p.getBookingId()) && "pay_1".equals(p.getRazorpayPaymentId())
                && p.getAmountPaise() == 500 && p.getStatus() == PaymentStatus.CAPTURED && p.getCapturedAt() != null));
        verify(kafka).send("payment.captured", booking.toString());
        clearInvocations(paymentRepo);
        order(PaymentStatus.CAPTURED, OffsetDateTime.now());
        webhook("payment_link.paid");
        verify(paymentRepo, never()).save(any());
    }
}
