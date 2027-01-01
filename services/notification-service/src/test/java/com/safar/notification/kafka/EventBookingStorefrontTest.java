package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.dto.EmailContext;
import com.safar.notification.service.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EventBookingStorefrontTest {

    @Mock InAppNotificationService inApp;
    @Mock EmailGateway emailGateway;
    @Mock EmailTemplateService emailTemplates;
    @Mock UserClient userClient;
    @Spy ObjectMapper objectMapper = new ObjectMapper();
    @Mock WhatsAppService whatsApp;
    @Mock SmsService sms;
    @InjectMocks EventBookingConsumer consumer;

    final String customerId = UUID.randomUUID().toString();
    final String vendorId = UUID.randomUUID().toString();

    String event(String extra) {
        return "{\"bookingId\":\"" + UUID.randomUUID() + "\",\"bookingRef\":\"SF-TEST1234\",\"chefId\":\"\","
                + "\"customerId\":\"" + customerId + "\",\"chefName\":\"Sa Re Ga Ma Events\",\"customerName\":\"Asha\","
                + "\"eventType\":\"SINGER\",\"eventDate\":\"2026-12-20\",\"eventTime\":\"19:00\",\"guestCount\":1,"
                + "\"venueAddress\":\"Flat 4\",\"city\":\"Hyderabad\",\"totalAmountPaise\":2300000,"
                + "\"advanceAmountPaise\":1150000,\"balanceAmountPaise\":1150000,\"durationHours\":4,"
                + "\"status\":\"ADVANCE_PAID\",\"serviceCategory\":\"LIVE_MUSIC\",\"customerEmail\":\"\","
                + "\"customerPhone\":\"9876543210\"" + extra + "}";
    }

    static final String SF = ",\"source\":\"STOREFRONT\",\"vendorUserId\":\"%s\",\"vendorName\":\"Sa Re Ga Ma Events\","
            + "\"respondBy\":\"4 Dec, 11:05 am\",\"itemsSummary\":\"Wedding sangeet x1 (Sufi, with sound, arrive 18:30)\"";

    @Test
    void vendorNeverReplied_tellsBothWhy() {
        when(userClient.getUser(customerId)).thenReturn(new UserClient.UserInfo("asha@example.com", "Asha", "9876543210"));
        when(userClient.getUser(vendorId)).thenReturn(new UserClient.UserInfo("vendor@example.com", "Ravi", "9123456789"));
        consumer.onEventBookingEvent(event(String.format(SF, vendorId) + ",\"bookingMode\":\"REQUEST_FIRST\",\"cancelCause\":\"VENDOR_NO_REPLY\""),
                "event.booking.cancelled");
        verify(inApp).create(eq(UUID.fromString(customerId)), any(), contains("You haven't been charged"), any(), any(), any());
        verify(inApp).create(eq(UUID.fromString(vendorId)), any(), contains("didn't confirm the request"), any(), any(), any());
        verify(emailGateway).send(eq("asha@example.com"), any(), any());
        verify(emailGateway).send(eq("vendor@example.com"), any(), any());
        verifyNoInteractions(emailTemplates);
    }

    @Test
    void storefrontAdvancePaid_notifiesCustomerAndVendor_onAllChannels() {
        when(userClient.getUser(customerId)).thenReturn(new UserClient.UserInfo("asha@example.com", "Asha", "9876543210"));
        when(userClient.getUser(vendorId)).thenReturn(new UserClient.UserInfo("vendor@example.com", "Ravi", "9123456789"));

        consumer.onEventBookingEvent(event(String.format(SF, vendorId)), "event.booking.advance.paid");

        // customer
        verify(inApp).create(eq(UUID.fromString(customerId)), eq("Payment Received"), contains("Sa Re Ga Ma Events"),
                eq("EVENT_BOOKING_ADVANCE_PAID"), anyString(), eq("EVENT_BOOKING"));
        verify(emailTemplates).sendHtmlEmail(eq("asha@example.com"), contains("Payment Received"), eq("event-booking-advance-paid"), any());
        verify(sms).sendServiceBookingPaid("9876543210", "SF-TEST1234", "Sa Re Ga Ma Events", "2026-12-20", "₹11,500");

        // vendor
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(inApp).create(eq(UUID.fromString(vendorId)), eq("New paid booking SF-TEST1234"), body.capture(),
                eq("STOREFRONT_BOOKING_PAID"), anyString(), eq("EVENT_BOOKING"));
        assertThat(body.getValue()).contains("Accept by 4 Dec, 11:05 am").contains("Sufi");
        verify(emailTemplates).sendHtmlEmail(eq("vendor@example.com"), contains("please accept"), eq("storefront-vendor-new-booking"), any());
        verify(sms).sendVendorNewBooking("9123456789", "SF-TEST1234", "2026-12-20",
                "Wedding sangeet x1 (Sufi, with sound, arrive 18:30)", "4 Dec, 11:05 am");
    }

    @Test
    void storefrontCreated_usesBookingPlacedWording_notInquiry() {
        when(userClient.getUser(customerId)).thenReturn(new UserClient.UserInfo("asha@example.com", "Asha", "9876543210"));

        consumer.onEventBookingEvent(event(String.format(SF, vendorId)), "event.booking.created");

        verify(inApp).create(eq(UUID.fromString(customerId)), eq("Booking placed with Sa Re Ga Ma Events"),
                contains("Pay the ₹11,500 advance"), eq("EVENT_BOOKING_CREATED"), anyString(), eq("EVENT_BOOKING"));
        verify(emailTemplates).sendHtmlEmail(eq("asha@example.com"), contains("Booking placed"), eq("storefront-booking-placed"), any());
        verifyNoInteractions(sms);
    }

    @Test
    void nonStorefrontAdvancePaid_unchanged_noSms() {
        when(userClient.getUser(customerId)).thenReturn(new UserClient.UserInfo("asha@example.com", "Asha", "9876543210"));

        consumer.onEventBookingEvent(event(""), "event.booking.advance.paid");

        verify(emailTemplates).sendHtmlEmail(eq("asha@example.com"), contains("Payment Received"), eq("event-booking-advance-paid"), any());
        verifyNoInteractions(sms);
        verify(inApp, never()).create(any(), contains("New paid booking"), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void newTemplates_renderWithRealThymeleaf() {
        ClassLoaderTemplateResolver r = new ClassLoaderTemplateResolver();
        r.setPrefix("templates/");
        r.setSuffix(".html");
        r.setTemplateMode("HTML");
        r.setCharacterEncoding("UTF-8");
        TemplateEngine engine = new org.thymeleaf.spring6.SpringTemplateEngine(); // SpEL, as in production
        engine.setTemplateResolver(r);

        EmailContext ctx = new EmailContext();
        ctx.setBookingId(UUID.randomUUID().toString());
        ctx.setBookingRef("SF-TEST1234");
        ctx.setCustomerName("Asha");
        ctx.setServiceDate("2026-12-20");
        ctx.setEventTime("19:00");
        ctx.setCity("Hyderabad");
        ctx.setTotalAmount("₹23,000");
        ctx.setAdvanceAmount("₹11,500");
        ctx.setExtras(Map.of("vendorName", "Sa Re Ga Ma Events", "respondBy", "4 Dec, 11:05 am",
                "itemsSummary", "Wedding sangeet x1 (Sufi)", "storefront", true));

        Context c = new Context();
        c.setVariable("ctx", ctx);
        String vendorHtml = engine.process("email/storefront-vendor-new-booking", c);
        assertThat(vendorHtml).contains("SF-TEST1234").contains("4 Dec, 11:05 am").contains("Wedding sangeet x1 (Sufi)")
                .contains("/vendor/bookings/" + ctx.getBookingId());
        String customerHtml = engine.process("email/storefront-booking-placed", c);
        assertThat(customerHtml).contains("Booking placed").contains("Sa Re Ga Ma Events").contains("₹11,500");
    }

    @Test
    void quoteOnlyRequest_emailsShowNoPrice() {
        ClassLoaderTemplateResolver r = new ClassLoaderTemplateResolver();
        r.setPrefix("templates/");
        r.setSuffix(".html");
        r.setTemplateMode("HTML");
        r.setCharacterEncoding("UTF-8");
        TemplateEngine engine = new org.thymeleaf.spring6.SpringTemplateEngine();
        engine.setTemplateResolver(r);
        for (boolean unpriced : new boolean[]{true, false}) {
            EmailContext ctx = new EmailContext();
            ctx.setBookingId(UUID.randomUUID().toString());
            ctx.setBookingRef("SF-TEST1234");
            ctx.setTotalAmount("₹777");
            ctx.setExtras(Map.of("vendorName", "Test Pandit", "respondBy", "", "itemsSummary", "Custom quote ×1",
                    "storefront", true, "requestFirst", true, "unpriced", unpriced));
            Context c = new Context();
            c.setVariable("ctx", ctx);
            for (String t : new String[]{"email/storefront-vendor-booking-request", "email/storefront-booking-placed"}) {
                String html = engine.process(t, c);
                assertThat(html).contains("Custom quote ×1");
                assertThat(html.contains("₹777")).as(t).isEqualTo(!unpriced);
            }
        }
    }

    // ── REQUEST_FIRST: vendor accepts + quotes before the customer pays ──

    static final String REQ = ",\"bookingMode\":\"REQUEST_FIRST\"";

    @Test
    void requestCreated_tellsCustomerNothingToPay_andPagesVendor() {
        when(userClient.getUser(customerId)).thenReturn(new UserClient.UserInfo("asha@example.com", "Asha", "9876543210"));
        when(userClient.getUser(vendorId)).thenReturn(new UserClient.UserInfo("vendor@example.com", "Ravi", "9123456789"));

        consumer.onEventBookingEvent(event(String.format(SF, vendorId) + REQ), "event.booking.created");

        verify(inApp).create(eq(UUID.fromString(customerId)), eq("Request sent to Sa Re Ga Ma Events"),
                contains("Nothing to pay yet"), eq("EVENT_BOOKING_CREATED"), anyString(), eq("EVENT_BOOKING"));
        verify(inApp).create(eq(UUID.fromString(vendorId)), eq("New booking request SF-TEST1234"),
                contains("accept by 4 Dec, 11:05 am"), eq("STOREFRONT_BOOKING_REQUEST"), anyString(), eq("EVENT_BOOKING"));
        verify(emailTemplates).sendHtmlEmail(eq("vendor@example.com"), contains("review & accept"),
                eq("storefront-vendor-booking-request"), any());
        verify(sms).sendVendorBookingRequest(eq("9123456789"), eq("SF-TEST1234"), eq("2026-12-20"), anyString(), eq("4 Dec, 11:05 am"));
        verify(sms, never()).sendServiceBookingPaid(any(), any(), any(), any(), any());
    }

    @Test
    void vendorAccepted_sendsCustomerThePaymentLink_withRevisedPrice() {
        when(userClient.getUser(customerId)).thenReturn(new UserClient.UserInfo("asha@example.com", "Asha", "9876543210"));

        consumer.onEventBookingEvent(event(String.format(SF, vendorId) + REQ
                + ",\"quoteChanged\":true,\"listedTotalPaise\":2000000,\"quoteNote\":\"Includes travel\""), "event.booking.quoted");

        verify(inApp).create(eq(UUID.fromString(customerId)), eq("Sa Re Ga Ma Events accepted your request"),
                contains("revised total of ₹23,000"), eq("EVENT_BOOKING_QUOTED"), anyString(), eq("EVENT_BOOKING"));
        verify(emailTemplates).sendHtmlEmail(eq("asha@example.com"), contains("pay ₹11,500"), eq("storefront-quote-ready"), any());
        verify(sms).sendServiceQuoteReady("9876543210", "Sa Re Ga Ma Events", "SF-TEST1234", "₹11,500");
    }

    @Test
    void requestPaid_confirmsBooking_vendorNotAskedToAcceptAgain() {
        when(userClient.getUser(customerId)).thenReturn(new UserClient.UserInfo("asha@example.com", "Asha", "9876543210"));
        when(userClient.getUser(vendorId)).thenReturn(new UserClient.UserInfo("vendor@example.com", "Ravi", "9123456789"));

        consumer.onEventBookingEvent(event(String.format(SF, vendorId) + REQ), "event.booking.advance.paid");

        verify(inApp).create(eq(UUID.fromString(customerId)), eq("Booking confirmed"), contains("is confirmed"),
                eq("EVENT_BOOKING_ADVANCE_PAID"), anyString(), eq("EVENT_BOOKING"));
        verify(inApp).create(eq(UUID.fromString(vendorId)), eq("Booking confirmed SF-TEST1234"), contains("paid the advance"),
                eq("STOREFRONT_BOOKING_PAID"), anyString(), eq("EVENT_BOOKING"));
        verify(sms).sendVendorAdvanceReceived("9123456789", "SF-TEST1234", "2026-12-20", "₹11,500");
        verify(sms, never()).sendVendorNewBooking(any(), any(), any(), any(), any());
    }

    @Test
    void requestTemplates_renderWithRealThymeleaf() {
        ClassLoaderTemplateResolver r = new ClassLoaderTemplateResolver();
        r.setPrefix("templates/");
        r.setSuffix(".html");
        r.setTemplateMode("HTML");
        r.setCharacterEncoding("UTF-8");
        TemplateEngine engine = new org.thymeleaf.spring6.SpringTemplateEngine();
        engine.setTemplateResolver(r);

        EmailContext ctx = new EmailContext();
        ctx.setBookingId(UUID.randomUUID().toString());
        ctx.setBookingRef("SF-TEST1234");
        ctx.setCustomerName("Asha");
        ctx.setServiceDate("2026-12-20");
        ctx.setEventTime("19:00");
        ctx.setCity("Hyderabad");
        ctx.setTotalAmount("₹25,000");
        ctx.setAdvanceAmount("₹12,500");
        ctx.setBalanceAmount("₹12,500");
        java.util.Map<String, Object> ex = new java.util.HashMap<>(Map.of("vendorName", "Sa Re Ga Ma Events",
                "respondBy", "4 Dec, 11:05 am", "itemsSummary", "Event organiser x1", "storefront", true,
                "requestFirst", true, "accepted", true, "quoteChanged", true, "listedTotal", "₹20,000",
                "quoteNote", "Includes travel"));
        ctx.setExtras(ex);
        Context c = new Context();
        c.setVariable("ctx", ctx);

        String quote = engine.process("email/storefront-quote-ready", c);
        assertThat(quote).contains("₹20,000").contains("₹25,000").contains("Includes travel")
                .contains("my-bookings?pay=" + ctx.getBookingId()).contains("Pay ₹12,500 advance");
        String vendorReq = engine.process("email/storefront-vendor-booking-request", c);
        assertThat(vendorReq).contains("New booking request").contains("4 Dec, 11:05 am");
        String placed = engine.process("email/storefront-booking-placed", c);
        assertThat(placed).contains("Request sent").contains("Nothing to pay yet").doesNotContain("Advance to pay now");
        String paid = engine.process("email/storefront-vendor-new-booking", c);
        assertThat(paid).contains("booking is confirmed").contains("View booking").doesNotContain("Please accept by");
    }

    // ── Appliance rental: ₹531 total, ₹265.50 advance + ₹300 refundable deposit ──

    String rental(boolean requestFirst) {
        return event(String.format(SF, vendorId) + (requestFirst ? REQ : "") + ",\"depositPaise\":30000")
                .replace("\"totalAmountPaise\":2300000", "\"totalAmountPaise\":53100")
                .replace("\"advanceAmountPaise\":1150000", "\"advanceAmountPaise\":56550")
                .replace("\"balanceAmountPaise\":1150000", "\"balanceAmountPaise\":26550");
    }

    /** The email that would be sent, rendered as in production, as plain text. */
    String rendered(String to, String template) {
        ArgumentCaptor<EmailContext> ctx = ArgumentCaptor.forClass(EmailContext.class);
        verify(emailTemplates).sendHtmlEmail(eq(to), anyString(), eq(template), ctx.capture());
        ClassLoaderTemplateResolver r = new ClassLoaderTemplateResolver();
        r.setPrefix("templates/email/");
        r.setSuffix(".html");
        r.setTemplateMode("HTML");
        r.setCharacterEncoding("UTF-8");
        TemplateEngine engine = new org.thymeleaf.spring6.SpringTemplateEngine();
        engine.setTemplateResolver(r);
        Context c = new Context();
        c.setVariable("ctx", ctx.getValue());
        return engine.process(template, c).replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ");
    }

    void users() {
        lenient().when(userClient.getUser(customerId)).thenReturn(new UserClient.UserInfo("asha@example.com", "Asha", "9876543210"));
        lenient().when(userClient.getUser(vendorId)).thenReturn(new UserClient.UserInfo("vendor@example.com", "Ravi", "9123456789"));
    }

    @Test
    void depositPaid_isShownApartFromTheAdvance() {
        users();
        consumer.onEventBookingEvent(rental(true), "event.booking.advance.paid");

        assertThat(rendered("asha@example.com", "event-booking-advance-paid"))
                .contains("Advance ₹265.50 Refundable deposit (returned after the rental) ₹300 Total paid now ₹565.50 Balance Due ₹265.50");
        assertThat(rendered("vendor@example.com", "storefront-vendor-new-booking"))
                .contains("Booking total ₹531 Advance paid by customer ₹265.50 Refundable deposit (held by BhramanKaro) ₹300")
                .doesNotContain("₹565.50");
        verify(inApp).create(eq(UUID.fromString(customerId)), any(),
                startsWith("₹565.50 (₹265.50 advance + ₹300 refundable deposit) received for SF-TEST1234"), any(), any(), any());
        verify(sms).sendServiceBookingPaid(any(), any(), any(), any(), eq("₹565.50"));   // what the customer paid
        verify(sms).sendVendorAdvanceReceived(any(), any(), any(), eq("₹265.50"));       // the vendor's share of it
    }

    @Test
    void depositToPay_isShownApartFromTheAdvance() {
        users();
        consumer.onEventBookingEvent(rental(true), "event.booking.quoted");
        assertThat(rendered("asha@example.com", "storefront-quote-ready"))
                .contains("Total ₹531 Advance ₹265.50 Refundable deposit (returned after the rental) ₹300 Pay now ₹565.50 Balance to the vendor later ₹265.50")
                .contains("Pay ₹565.50 Not what");

        consumer.onEventBookingEvent(rental(false), "event.booking.created");
        assertThat(rendered("asha@example.com", "storefront-booking-placed"))
                .contains("Pay ₹565.50 to confirm it")
                .contains("Advance ₹265.50 Refundable deposit (returned after the rental) ₹300 Pay now ₹565.50");
        verify(inApp).create(any(), eq("Booking placed with Sa Re Ga Ma Events"),
                contains("Pay ₹565.50 (₹265.50 advance + ₹300 refundable deposit) to confirm it."), any(), any(), any());
    }

    @Test
    void noDeposit_emailsReadAsBefore() {
        users();
        String sf = String.format(SF, vendorId);
        consumer.onEventBookingEvent(event(sf + REQ), "event.booking.advance.paid");
        consumer.onEventBookingEvent(event(sf + REQ), "event.booking.quoted");
        consumer.onEventBookingEvent(event(sf), "event.booking.created");
        assertThat(rendered("asha@example.com", "event-booking-advance-paid")).contains("Advance Paid ₹11,500 Balance Due").doesNotContain("deposit");
        assertThat(rendered("vendor@example.com", "storefront-vendor-new-booking")).contains("Advance paid by customer ₹11,500").doesNotContain("deposit");
        assertThat(rendered("asha@example.com", "storefront-quote-ready")).contains("Pay now (advance) ₹11,500").contains("Pay ₹11,500 advance").doesNotContain("deposit");
        assertThat(rendered("asha@example.com", "storefront-booking-placed")).contains("Pay the ₹11,500 advance to confirm it").contains("Advance to pay now ₹11,500").doesNotContain("deposit");
    }

    @Test
    void requestWithDeposit_asksForNothingYet() {
        users();
        consumer.onEventBookingEvent(rental(true), "event.booking.created");
        assertThat(rendered("asha@example.com", "storefront-booking-placed")).contains("Nothing to pay yet")
                .doesNotContain("Pay now").doesNotContain("₹565.50");
    }

    @Test
    void smsVariables_areAsciiAndCapped() {
        assertThat(SmsService.truncate("Wedding sangeet ×1 (Sufi, with sound, arrive 18:30)", 30))
                .hasSizeLessThanOrEqualTo(30).doesNotContain("×").endsWith("...");
        assertThat(SmsService.truncate("Short", 30)).isEqualTo("Short");
    }

    @Test
    void refund_isAlsoEmailed_soTheCustomerHearsWithoutAnSmsTemplate() {
        when(userClient.getUser(customerId)).thenReturn(new UserClient.UserInfo("asha@example.com", "Asha", "9876543210"));
        consumer.onEventBookingEvent(event(",\"refundAmountPaise\":27000"), "event.booking.refunded");
        verify(emailGateway).send(eq("asha@example.com"), contains("Refund of ₹270 sent"), contains("SF-TEST1234"));
    }
}
