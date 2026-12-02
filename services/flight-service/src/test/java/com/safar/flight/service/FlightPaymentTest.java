package com.safar.flight.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.flight.adapter.FlightProviderRegistry;
import com.safar.flight.entity.FlightBooking;
import com.safar.flight.entity.FlightBookingStatus;
import com.safar.flight.repository.FlightBookingRepository;
import com.safar.flight.repository.FlightSearchEventRepository;
import com.safar.flight.repository.RefundApprovalRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.WebClient;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FlightPaymentTest {

    private static final String SECRET = "test_secret";

    @Mock FlightProviderRegistry registry;
    @Mock FlightBookingRepository bookingRepository;
    @Mock FlightSearchEventRepository searchEventRepository;
    @Mock RefundApprovalRepository refundApprovalRepository;
    @Mock KafkaTemplate<String, String> kafkaTemplate;

    RazorpayService razorpay;
    FlightBookingService service;
    UUID userId = UUID.randomUUID();
    UUID bookingId = UUID.randomUUID();
    FlightBooking booking;

    @BeforeEach
    void setUp() {
        razorpay = spy(new RazorpayService(mock(WebClient.class), new ObjectMapper()));
        ReflectionTestUtils.setField(razorpay, "keyId", "rzp_test_x");
        ReflectionTestUtils.setField(razorpay, "keySecret", SECRET);
        service = new FlightBookingService(registry, bookingRepository, searchEventRepository,
                refundApprovalRepository, kafkaTemplate, new ObjectMapper(), razorpay);
        booking = FlightBooking.builder()
                .id(bookingId).userId(userId).bookingRef("SF-TEST1234")
                .status(FlightBookingStatus.PENDING_PAYMENT)
                .departureDate(java.time.LocalDate.now().plusDays(7))
                .totalAmountPaise(500_000L).platformFeePaise(10_000L)
                .razorpayOrderId("order_server1")
                .build();
        lenient().when(bookingRepository.findById(bookingId)).thenReturn(Optional.of(booking));
        lenient().when(bookingRepository.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private static String sign(String orderId, String paymentId) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal((orderId + "|" + paymentId).getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void validSignatureConfirmsBooking() throws Exception {
        var resp = service.confirmPayment(userId, bookingId, "order_server1", "pay_1", sign("order_server1", "pay_1"));
        assertThat(resp.status()).isEqualTo(FlightBookingStatus.CONFIRMED);
        assertThat(resp.paymentStatus()).isEqualTo("PAID");
    }

    @Test
    void fakePaymentIdsAreRejected() {
        assertThatThrownBy(() -> service.confirmPayment(userId, bookingId, "order_server1", "pay_safar_123", "bogus"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(booking.getStatus()).isEqualTo(FlightBookingStatus.PENDING_PAYMENT);
    }

    @Test
    void validSignatureForAnotherOrderIsRejected() throws Exception {
        // A real, cheaper payment made against some other order must not confirm this booking.
        assertThatThrownBy(() -> service.confirmPayment(userId, bookingId, "order_other", "pay_1", sign("order_other", "pay_1")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(booking.getStatus()).isEqualTo(FlightBookingStatus.PENDING_PAYMENT);
    }

    @Test
    void noKeysAndNoSandboxRefusesConfirm() {
        ReflectionTestUtils.setField(razorpay, "keySecret", "");
        assertThatThrownBy(() -> service.confirmPayment(userId, bookingId, null, null, null))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void otherUsersCannotReadBooking() {
        assertThatThrownBy(() -> service.getBooking(UUID.randomUUID(), bookingId))
                .isInstanceOf(java.util.NoSuchElementException.class);
        assertThat(service.getBooking(userId, bookingId).bookingRef()).isEqualTo("SF-TEST1234");
    }

    private void markPaid() {
        booking.setStatus(FlightBookingStatus.CONFIRMED);
        booking.setPaymentStatus("PAID");
        booking.setRazorpayPaymentId("pay_real1");
        booking.setProvider("DUFFEL");
    }

    @Test
    void userCancelSendsRealRazorpayRefund() {
        markPaid();
        doReturn("rfnd_1").when(razorpay).refund("pay_real1", 500_000L, "SF-TEST1234");
        var resp = service.cancelBooking(userId, bookingId);
        verify(razorpay).refund("pay_real1", 500_000L, "SF-TEST1234");
        assertThat(resp.status()).isEqualTo(FlightBookingStatus.REFUNDED);
        assertThat(booking.getRazorpayRefundId()).isEqualTo("rfnd_1");
        assertThat(booking.getPaymentStatus()).isEqualTo("REFUND_INITIATED");
    }

    @Test
    void failedRazorpayRefundIsRecordedForRetry() {
        markPaid();
        doThrow(new IllegalStateException("Razorpay refund failed: 400 BAD_REQUEST"))
                .when(razorpay).refund(any(), anyLong(), any());
        var resp = service.cancelBooking(userId, bookingId);
        assertThat(resp.status()).isEqualTo(FlightBookingStatus.CANCELLED);
        assertThat(booking.getPaymentStatus()).isEqualTo("REFUND_FAILED");
        assertThat(booking.getRefundError()).contains("400");

        // Admin retry succeeds
        doReturn("rfnd_2").when(razorpay).refund(any(), anyLong(), any());
        service.adminRefund(bookingId, null);
        assertThat(booking.getStatus()).isEqualTo(FlightBookingStatus.REFUNDED);
        assertThat(booking.getRazorpayRefundId()).isEqualTo("rfnd_2");
        assertThat(booking.getRefundError()).isNull();
    }

    @Test
    void adminRefundGuards() {
        // unpaid booking: nothing to refund
        assertThatThrownBy(() -> service.adminRefund(bookingId, null)).isInstanceOf(IllegalStateException.class);
        markPaid();
        // more than the customer paid (fare 5000 + fee 100)
        assertThatThrownBy(() -> service.adminRefund(bookingId, 510_001L)).isInstanceOf(IllegalArgumentException.class);
        doReturn("rfnd_3").when(razorpay).refund(any(), anyLong(), any());
        service.adminRefund(bookingId, 510_000L);
        // no second refund
        assertThatThrownBy(() -> service.adminRefund(bookingId, 100L)).isInstanceOf(IllegalStateException.class);
        verify(razorpay, times(1)).refund(any(), anyLong(), any());
    }

    @Test
    void paymentOrderReusesServerOrderAndChargesFarePlusFee() {
        var resp = service.createPaymentOrder(userId, bookingId);
        assertThat(resp.get("razorpayOrderId")).isEqualTo("order_server1");
        assertThat(resp.get("amountPaise")).isEqualTo(510_000L);
    }
}
