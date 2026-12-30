package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.service.*;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ChefEventConsumerTest {

    private final InAppNotificationService inApp = mock(InAppNotificationService.class);
    private final ChefEventConsumer consumer = new ChefEventConsumer(inApp, mock(EmailGateway.class),
            mock(EmailTemplateService.class), mock(UserClient.class), new ObjectMapper());
    private final UUID customer = UUID.randomUUID(), page = UUID.randomUUID(), cook = UUID.randomUUID();

    private String event(boolean told) {
        return "{\"bookingId\":\"b1\",\"bookingRef\":\"SC-1\",\"chefId\":\"" + page + "\",\"customerId\":\"" + customer
                + "\",\"totalAmountPaise\":80000,\"chefEarningsPaise\":68000" + (told ? ",\"chefUserId\":\"" + cook + "\"" : "") + "}";
    }

    @Test
    void theCooksAccountIsTold_notTheCooksPage_withWhatTheCookEarns() {
        consumer.onChefBookingEvent(event(true), "chef.booking.confirmed");
        verify(inApp).create(eq(cook), any(), contains("You earn ₹680."), any(), eq("b1"), eq("VENDOR_BOOKING"));
        verify(inApp).create(eq(customer), any(), any(), any(), eq("b1"), eq("CHEF_BOOKING"));
        verify(inApp, never()).create(eq(page), any(), any(), any(), any(), any());
    }

    @Test
    void beforeThePaymentOnlyTheCustomerIsTold() {
        consumer.onChefBookingEvent(event(false), "chef.booking.created");
        consumer.onChefBookingEvent(event(true), "chef.booking.payment.confirmed");   // the job message goes separately
        verify(inApp, times(2)).create(eq(customer), any(), any(), any(), any(), any());
        verifyNoMoreInteractions(inApp);
    }
}
