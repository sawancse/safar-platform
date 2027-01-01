package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.service.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Driver bookings: quick-book receipt SMS, final-bill SMS, refund SMS. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DriverTripNotificationTest {

    @Mock InAppNotificationService inApp;
    @Mock EmailGateway emailGateway;
    @Mock EmailTemplateService emailTemplates;
    @Mock UserClient userClient;
    @Spy ObjectMapper objectMapper = new ObjectMapper();
    @Mock WhatsAppService whatsApp;
    @Mock SmsService sms;
    @InjectMocks EventBookingConsumer consumer;

    final String customerId = UUID.randomUUID().toString();

    String event(long total, long advance, long balance, String extra) {
        return "{\"bookingId\":\"" + UUID.randomUUID() + "\",\"bookingRef\":\"DR-TEST1234\",\"chefId\":\"\","
                + "\"customerId\":\"" + customerId + "\",\"chefName\":\"Raju Travels\",\"customerName\":\"Asha\","
                + "\"eventType\":\"DRIVER_OUTSTATION\",\"eventDate\":\"2026-12-20\",\"eventTime\":\"06:00\",\"guestCount\":1,"
                + "\"venueAddress\":\"Flat 4\",\"city\":\"Bengaluru\",\"totalAmountPaise\":" + total + ","
                + "\"advanceAmountPaise\":" + advance + ",\"balanceAmountPaise\":" + balance + ",\"durationHours\":48,"
                + "\"status\":\"IN_PROGRESS\",\"serviceCategory\":\"DRIVER_HIRE\",\"customerEmail\":\"\","
                + "\"customerPhone\":\"9876543210\"" + extra + "}";
    }

    @Test
    void settledTripSendsFinalBillWithBalance() {
        consumer.onEventBookingEvent(event(1_200_000, 500_000, 700_000,
                ",\"source\":\"STOREFRONT\",\"settledKm\":640,\"refundDuePaise\":0"), "event.booking.settled");
        verify(sms).sendDriverTripBill("9876543210", "DR-TEST1234", "640", "₹12,000", "₹7,000");
        verify(inApp).create(eq(UUID.fromString(customerId)), contains("final bill ₹12,000"), contains("Balance due: ₹7,000"),
                eq("EVENT_BOOKING_SETTLED"), anyString(), eq("EVENT_BOOKING"));
    }

    @Test
    void settledTripUnderTheAdvanceMentionsTheRefund() {
        consumer.onEventBookingEvent(event(300_000, 500_000, 0,
                ",\"source\":\"STOREFRONT\",\"settledKm\":90,\"refundDuePaise\":200000"), "event.booking.settled");
        verify(sms).sendDriverTripBill("9876543210", "DR-TEST1234", "90", "₹3,000", "₹0");
        verify(inApp).create(any(), anyString(), contains("₹2,000 is being refunded"), eq("EVENT_BOOKING_SETTLED"), anyString(), anyString());
    }

    @Test
    void refundProcessedSendsRefundSms() {
        consumer.onEventBookingEvent(event(300_000, 500_000, 0,
                ",\"source\":\"STOREFRONT\",\"refundStatus\":\"PROCESSED\",\"refundAmountPaise\":200000"), "event.booking.refunded");
        verify(sms).sendRefundProcessed("9876543210", "DR-TEST1234", "₹2,000");
    }

    @Test
    void quickBookDriverAdvanceSendsReceiptSms() {
        consumer.onEventBookingEvent(event(70_682, 42_409, 28_273, ""), "event.booking.advance.paid");
        verify(sms).sendServiceBookingPaid("9876543210", "DR-TEST1234", "BhramanKaro Drivers", "2026-12-20", "₹424.09");
    }
}
