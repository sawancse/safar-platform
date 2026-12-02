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
        razorpay = new RazorpayService(mock(WebClient.class), new ObjectMapper());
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

    @Test
    void paymentOrderReusesServerOrderAndChargesFarePlusFee() {
        var resp = service.createPaymentOrder(userId, bookingId);
        assertThat(resp.get("razorpayOrderId")).isEqualTo("order_server1");
        assertThat(resp.get("amountPaise")).isEqualTo(510_000L);
    }
}
