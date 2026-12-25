package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.service.EmailGateway;
import com.safar.notification.service.InAppNotificationService;
import com.safar.notification.service.UserClient;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class EventReminderConsumerTest {

    private final InAppNotificationService inApp = mock(InAppNotificationService.class);
    private final EmailGateway email = mock(EmailGateway.class);
    private final UserClient users = mock(UserClient.class);
    private final EventReminderConsumer consumer = new EventReminderConsumer(inApp, email, users, new ObjectMapper(), "team@example.com");
    private final UUID customer = UUID.randomUUID();
    private final UUID vendor = UUID.randomUUID();

    private void send(String kind) {
        consumer.onReminder("""
                {"kind":"%s","bookingId":"b1","bookingRef":"SF-1","customerId":"%s","partnerId":"%s",
                 "partnerName":"Asha Music","date":"26 Dec","time":"19:00","locality":"Varthur",
                 "deadline":"25 Dec, 8:00 pm","advancePaise":500000,"balancePaise":250000}""".formatted(kind, customer, vendor));
    }

    @Test
    void replyGoesToTheVendor_andPaymentToTheCustomer() {
        send("REPLY_1");
        verify(inApp).create(eq(vendor), any(), contains("Reply by 25 Dec, 8:00 pm"), any(), eq("b1"), any());
        send("ADVANCE_1");
        verify(inApp).create(eq(customer), any(), contains("\u20B95,000"), any(), any(), any());
        send("BALANCE_2");
        verify(inApp).create(eq(customer), any(), contains("\u20B92,500"), any(), any(), any());
        verify(inApp, times(3)).create(any(), any(), any(), any(), any(), any());
    }

    @Test
    void jobTomorrow_goesToBoth() {
        send("TOMORROW");
        verify(inApp).create(eq(customer), any(), contains("Asha Music is coming tomorrow at 19:00"), any(), any(), any());
        verify(inApp).create(eq(vendor), any(), contains("Varthur"), any(), any(), any());
    }

    @Test
    void lastReminder_alsoTellsTheTeamToCall() {
        send("REPLY_1");
        verifyNoInteractions(email);
        send("REPLY_2");
        verify(email).send(eq("team@example.com"), contains("Call Asha Music"), contains("cancelled automatically at 25 Dec, 8:00 pm"));
    }

    @Test
    void anUnreadableMessage_isSkipped() {
        consumer.onReminder("not json");
        verifyNoInteractions(inApp, email);
    }
}
