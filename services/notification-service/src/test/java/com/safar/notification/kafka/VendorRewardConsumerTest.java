package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.service.EmailGateway;
import com.safar.notification.service.InAppNotificationService;
import com.safar.notification.service.UserClient;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VendorRewardConsumerTest {

    @Test
    void tellsTheVendorInTheAppEvenWithoutAnEmailAddress() {
        InAppNotificationService inApp = mock(InAppNotificationService.class);
        UserClient users = mock(UserClient.class);
        EmailGateway email = mock(EmailGateway.class);
        UUID vendor = UUID.randomUUID();

        new VendorRewardConsumer(inApp, users, email, new ObjectMapper()).onAvailable(
                "{\"id\":\"r1\",\"vendorUserId\":\"" + vendor + "\",\"amountPaise\":50000,\"bookingRef\":\"SF-1\"}");

        verify(inApp).create(eq(vendor), eq("₹500 added to your BhramanKaro wallet"), contains("SF-1"),
                eq("VENDOR_REWARD"), eq("r1"), anyString());
        verifyNoInteractions(email);
    }
}
