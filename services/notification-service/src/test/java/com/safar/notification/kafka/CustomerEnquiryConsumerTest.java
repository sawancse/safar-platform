package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.service.EmailGateway;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CustomerEnquiryConsumerTest {

    private final EmailGateway email = mock(EmailGateway.class);
    private final CustomerEnquiryConsumer consumer = new CustomerEnquiryConsumer(email, new ObjectMapper(), "team@example.com");

    @Test
    void emailsTheTeamWithoutEmptyLines() {
        consumer.onEnquiry("{\"name\":\"Asha\",\"phone\":\"+919876543210\",\"serviceType\":\"DRIVER_HIRE\",\"city\":\"Supaul\",\"eventDate\":\"\"}");
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(email).send(eq("team@example.com"), eq("New customer request: driver hire in Supaul"), body.capture());
        assertThat(body.getValue()).contains("Phone: +919876543210").doesNotContain("Date:").doesNotContain("Email:").doesNotContain("Area:");
    }

    @Test
    void typedTextCannotActAsHtml() {
        consumer.onEnquiry("{\"name\":\"<b>x</b>\",\"phone\":\"+919876543210\",\"email\":\"asha@example.com\",\"serviceType\":\"PANDIT\",\"city\":\"Patna\",\"area\":\"Kankarbagh\"}");
        verify(email).send(any(), any(), contains("Name: &lt;b&gt;x&lt;/b&gt;<br>"));
        verify(email).send(any(), any(), contains("Email: asha@example.com"));
        verify(email).send(any(), any(), contains("City: Patna<br>\nArea: Kankarbagh<br>"));
    }

    @Test
    void aBadMessageIsSkipped() {
        assertThatCode(() -> consumer.onEnquiry("not json")).doesNotThrowAnyException();
        verifyNoInteractions(email);
    }
}
