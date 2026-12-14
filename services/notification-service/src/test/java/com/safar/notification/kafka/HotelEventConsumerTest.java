package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.dto.EmailContext;
import com.safar.notification.service.EmailTemplateService;
import com.safar.notification.service.InAppNotificationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class HotelEventConsumerTest {

    @Mock EmailTemplateService emailTemplates;
    @Mock InAppNotificationService inApp;
    @Spy ObjectMapper objectMapper = new ObjectMapper();
    @InjectMocks HotelEventConsumer consumer;

    final String userId = UUID.randomUUID().toString();
    final String bookingId = UUID.randomUUID().toString();

    String event(String extra) {
        return "{\"bookingId\":\"" + bookingId + "\",\"bookingRef\":\"HBTEST0001\",\"userId\":\"" + userId + "\","
                + "\"supplier\":\"LITEAPI\",\"hotelId\":\"lp1\",\"hotelName\":\"Treebo Acsys\",\"city\":\"Hyderabad\","
                + "\"roomName\":\"Standard Room\",\"checkin\":\"2027-01-10\",\"checkout\":\"2027-01-12\","
                + "\"rooms\":1,\"adults\":2,\"children\":0,\"sellAmountPaise\":515300,"
                + "\"hotelConfirmationCode\":\"HC-77\",\"guestName\":\"Asha Rao\",\"guestEmail\":\"asha@example.com\""
                + extra + "}";
    }

    @Test
    void confirmed_sendsVoucherEmailAndInApp() {
        consumer.onHotelEvent(event(",\"status\":\"CONFIRMED\""), "hotel.booking.confirmed");

        ArgumentCaptor<EmailContext> ctx = ArgumentCaptor.forClass(EmailContext.class);
        verify(emailTemplates).sendHtmlEmail(eq("asha@example.com"),
                eq("Booking confirmed: Treebo Acsys — HBTEST0001"), eq("hotel-booking-confirmed"), ctx.capture());
        EmailContext c = ctx.getValue();
        assertThat(c.getGuestName()).isEqualTo("Asha");
        assertThat(c.getNights()).isEqualTo(2);
        assertThat(c.getCheckIn()).isEqualTo("Sun, 10 Jan 2027");
        assertThat(c.getHotelConfirmationCode()).isEqualTo("HC-77");
        assertThat(c.getBookingUrl()).isEqualTo("https://bhramankaro.com/hotels/booking/" + bookingId);
        verify(inApp).create(eq(UUID.fromString(userId)), eq("Hotel booking confirmed"), contains("HBTEST0001"),
                eq("HOTEL_CONFIRMED"), eq(bookingId), eq("HOTEL_BOOKING"));
    }

    @Test
    void cancelled_withRefund_and_withoutRefund() {
        consumer.onHotelEvent(event(",\"refundAmountPaise\":300000"), "hotel.booking.cancelled");
        ArgumentCaptor<EmailContext> ctx = ArgumentCaptor.forClass(EmailContext.class);
        verify(emailTemplates).sendHtmlEmail(anyString(), startsWith("Booking cancelled"), eq("hotel-booking-cancelled"), ctx.capture());
        assertThat(ctx.getValue().getHotelRefunded()).isTrue();
        assertThat(ctx.getValue().getRefundAmount()).contains("3,000");

        EmailContext none = HotelEventConsumer.buildContext(
                new ObjectMapper().valueToTree(java.util.Map.of("bookingRef", "HB2", "refundAmountPaise", 0)), false);
        assertThat(none.getHotelRefunded()).isFalse();
        assertThat(HotelEventConsumer.inAppMessage(none, false)).doesNotContain("Refund");
    }

    @Test
    void badOrPartialEvents_neverThrow_andSkipEmail() {
        consumer.onHotelEvent("not json", "hotel.booking.confirmed");
        consumer.onHotelEvent("{\"hotelName\":\"X\"}", "hotel.booking.confirmed");          // no bookingRef
        consumer.onHotelEvent("{\"bookingRef\":\"HB3\",\"userId\":\"not-a-uuid\"}", "hotel.booking.confirmed");
        verifyNoInteractions(emailTemplates);
    }

    @Test
    void emailFailure_doesNotStopInApp() {
        doThrow(new RuntimeException("smtp down")).when(emailTemplates).sendHtmlEmail(any(), any(), any(), any());
        consumer.onHotelEvent(event(""), "hotel.booking.confirmed");
        verify(inApp).create(any(), any(), any(), any(), any(), any());
    }

    @Test
    void templatesRender() {
        ClassLoaderTemplateResolver r = new ClassLoaderTemplateResolver();
        r.setPrefix("templates/");
        r.setSuffix(".html");
        r.setTemplateMode("HTML");
        r.setCharacterEncoding("UTF-8");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(r);

        EmailContext confirmed = HotelEventConsumer.buildContext(
                new ObjectMapper().valueToTree(java.util.Map.of(
                        "bookingId", bookingId, "bookingRef", "HBTEST0001", "hotelName", "Treebo Acsys",
                        "city", "Hyderabad", "roomName", "Standard Room", "checkin", "2027-01-10",
                        "checkout", "2027-01-12", "rooms", 1, "adults", 2, "sellAmountPaise", 515300)), true);
        Context c = new Context();
        c.setVariable("ctx", confirmed);
        String html = engine.process("email/hotel-booking-confirmed", c);
        assertThat(html).contains("Treebo Acsys").contains("HBTEST0001").contains("2 nights · 1 room · 2 adults")
                .contains("/hotels/booking/" + bookingId).doesNotContain("Hotel Confirmation");

        EmailContext cancelled = HotelEventConsumer.buildContext(
                new ObjectMapper().valueToTree(java.util.Map.of("bookingRef", "HB2", "hotelName", "H", "refundAmountPaise", 0)), false);
        c.setVariable("ctx", cancelled);
        String html2 = engine.process("email/hotel-booking-cancelled", c);
        assertThat(html2).contains("No refund applies").contains("HB2");
    }
}
