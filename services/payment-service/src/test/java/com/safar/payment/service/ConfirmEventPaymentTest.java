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

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Event advance / balance: only a real, captured payment for this booking's order counts. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ConfirmEventPaymentTest {

    @Mock PaymentRepository paymentRepo;
    @Mock RazorpayGateway razorpayGateway;
    @InjectMocks BookingPaymentService service;

    final UUID booking = UUID.randomUUID();
    Payment row;

    @BeforeEach
    void setUp() {
        row = Payment.builder().id(UUID.randomUUID()).bookingId(booking).razorpayOrderId("order_1")
                .amountPaise(50_000L).status(PaymentStatus.CREATED).build();
        when(paymentRepo.findByRazorpayOrderId("order_1")).thenReturn(Optional.of(row));
        when(paymentRepo.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private void razorpay(String status, String order, long amount) throws Exception {
        when(razorpayGateway.fetchPayment("pay_1")).thenReturn(new RazorpayGateway.PaymentInfo("pay_1", status, order, amount, 0));
    }

    @Test
    void recordsTheRazorpayPaymentId() throws Exception {
        razorpay("captured", "order_1", 50_000);
        Payment p = service.confirmEventPayment(booking, "order_1", "pay_1", 50_000);
        assertThat(p.getRazorpayPaymentId()).isEqualTo("pay_1");
        assertThat(p.getStatus()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(p.getCapturedAt()).isNotNull();
    }

    @Test
    void rejectsMadeUpOrForeignPayments() throws Exception {
        when(razorpayGateway.fetchPayment("pay_fake")).thenThrow(new RuntimeException("BAD_REQUEST_ERROR: The id provided does not exist"));
        assertThatThrownBy(() -> service.confirmEventPayment(booking, "order_1", "pay_fake", 50_000))
                .isNotInstanceOf(IllegalArgumentException.class);   // surfaced as "couldn't check" (502), never accepted
        razorpay("captured", "order_OTHER", 50_000);
        assertThatThrownBy(() -> service.confirmEventPayment(booking, "order_1", "pay_1", 50_000))
                .hasMessageContaining("doesn't belong to this order");
        assertThatThrownBy(() -> service.confirmEventPayment(UUID.randomUUID(), "order_1", "pay_1", 50_000))
                .hasMessageContaining("another booking");
        assertThatThrownBy(() -> service.confirmEventPayment(booking, "order_unknown", "pay_1", 50_000))
                .hasMessageContaining("Unknown payment order");
        assertThat(row.getRazorpayPaymentId()).isNull();
    }

    @Test
    void rejectsUnderpaymentAndUnfinishedPayments() throws Exception {
        razorpay("captured", "order_1", 100);
        assertThatThrownBy(() -> service.confirmEventPayment(booking, "order_1", "pay_1", 50_000))
                .hasMessageContaining("less than");
        razorpay("failed", "order_1", 50_000);
        assertThatThrownBy(() -> service.confirmEventPayment(booking, "order_1", "pay_1", 50_000))
                .hasMessageContaining("not completed");
        assertThat(row.getRazorpayPaymentId()).isNull();
    }

    @Test
    void idempotentButStillChecksTheAmount() throws Exception {
        row.setRazorpayPaymentId("pay_1");          // e.g. recorded by the signed webhook
        assertThat(service.confirmEventPayment(booking, "order_1", "pay_1", 50_000)).isSameAs(row);
        verify(razorpayGateway, never()).fetchPayment(anyString());
        assertThatThrownBy(() -> service.confirmEventPayment(booking, "order_1", "pay_1", 60_000))
                .hasMessageContaining("less than");
        assertThatThrownBy(() -> service.confirmEventPayment(booking, "order_1", "pay_2", 50_000))
                .hasMessageContaining("different payment");
    }

    @Test
    void webhookPaymentIdIsExtracted() {
        String payload = "{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_W1\",\"order_id\":\"order_1\"}}}}";
        assertThat(BookingPaymentService.webhookPaymentId(payload)).isEqualTo("pay_W1");
        assertThat(BookingPaymentService.webhookPaymentId("{}")).isNull();
    }
}
