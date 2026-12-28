package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.service.EmailGateway;
import com.safar.notification.service.InAppNotificationService;
import com.safar.notification.service.SmsService;
import com.safar.notification.service.UserClient;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VendorAssignedConsumerTest {

    private final InAppNotificationService inApp = mock(InAppNotificationService.class);
    private final UserClient users = mock(UserClient.class);
    private final EmailGateway email = mock(EmailGateway.class);
    private final SmsService sms = mock(SmsService.class);
    private final VendorAssignedConsumer consumer = new VendorAssignedConsumer(inApp, users, email, sms, new ObjectMapper());

    private static String event(String userId, String mail, boolean link) {
        return "{\"eventBookingId\":\"b1\",\"bookingRef\":\"SE-1\",\"vendor\":{\"userId\":\"" + userId + "\",\"email\":\"" + mail
                + "\",\"phone\":\"9811111111\",\"whatsapp\":\"9822222222\"},\"event\":{\"date\":\"2026-12-31\",\"city\":\"Supaul\"}"
                + (link ? ",\"jobUrl\":\"https://example.test/job/tok123\",\"jobMessage\":\"Open https://example.test/job/tok123\"" : "") + "}";
    }

    @Test
    void aVendorWithoutALoginGetsEmailAndSms() {
        consumer.onAssigned(event("", "v@example.test", true));
        verify(email).send(eq("v@example.test"), eq("New job SE-1 on 2026-12-31"), contains("https://example.test/job/tok123"));
        verify(sms).sendVendorJobAssigned("9822222222", "SE-1", "2026-12-31", "tok123");
        verifyNoInteractions(inApp, users);
    }

    @Test
    void oneBrokenChannelDoesNotStopTheOthers() {
        UUID user = UUID.randomUUID();
        when(users.getUser(user.toString())).thenThrow(new RuntimeException("down"));
        doThrow(new RuntimeException("down")).when(inApp).create(any(), any(), any(), any(), any(), any());
        consumer.onAssigned(event(user.toString(), "", true));
        verify(inApp).create(eq(user), anyString(), contains("Supaul"), eq("VENDOR_ASSIGNED"), eq("b1"), anyString());
        verifyNoInteractions(email);
        verify(sms).sendVendorJobAssigned(any(), any(), any(), any());
    }

    @Test
    void eventsWithoutALinkTellNobody() {
        consumer.onAssigned(event("", "v@example.test", false));
        consumer.onAssigned("not json");
        verifyNoInteractions(inApp, users, email, sms);
    }
}
