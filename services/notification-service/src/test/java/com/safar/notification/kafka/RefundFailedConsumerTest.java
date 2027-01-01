package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.service.EmailGateway;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RefundFailedConsumerTest {

    private final EmailGateway email = mock(EmailGateway.class);
    private final RefundFailedConsumer consumer = new RefundFailedConsumer(email, new ObjectMapper(), "team@example.com");

    private String body(String subject) {
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(email).send(eq("team@example.com"), eq(subject), body.capture());
        return body.getValue();
    }

    @Test
    void lastFailure_saysWhatToDo() {
        consumer.onRefundFailed("""
                {"bookingId":"b1","bookingRef":"SE-1","what":"Deposit refund","amountPaise":30050,"tries":3,"willRetry":false,
                 "error":"Your account does not have enough balance to carry out the refund operation.","page":"service-bookings"}""");
        String body = body("Action needed, refund failed: \u20B9300.50 for SE-1");
        System.out.println(body);
        assertThat(body).contains("Booking: SE-1").contains("Tries so far: 3").contains("at least \u20B9300.50")
                .contains("will NOT try again").contains("admin.bhramankaro.com/service-bookings");
    }

    @Test
    void firstFailure_withoutAnAmount() {
        consumer.onRefundFailed("""
                {"bookingId":"b1","bookingRef":"BK-1","what":"Refund of a cancelled stay","tries":1,"willRetry":true,"error":"<down>","page":"refunds"}""");
        assertThat(body("Refund failed: for BK-1")).contains("tries again by itself").contains("&lt;down&gt;")
                .doesNotContain("Amount").doesNotContain("Razorpay").contains("admin.bhramankaro.com/refunds");
    }

    @Test
    void aBadMessageIsSkipped() {
        assertThatCode(() -> consumer.onRefundFailed("not json")).doesNotThrowAnyException();
        verifyNoInteractions(email);
    }
}
