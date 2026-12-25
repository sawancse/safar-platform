package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** REQUEST_FIRST storefront bookings: vendor revises the quote, then the customer pays. */
class StorefrontRequestFirstTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void splitRecomputesAdvanceFeeAndPayout() {
        StorefrontPricing.Split s = StorefrontPricing.split(2_500_000L, new BigDecimal("15"));
        assertEquals(250_000L, s.advancePaise());     // 10% advance
        assertEquals(2_250_000L, s.balancePaise());
        assertEquals(375_000L, s.platformFeePaise());
        assertEquals(2_125_000L, s.vendorPayoutPaise());
    }

    @Test
    void splitRejectsZeroTotal() {
        assertThrows(IllegalArgumentException.class, () -> StorefrontPricing.split(0, BigDecimal.TEN));
    }

    @Test
    void withQuoteStoresRevisionAndUpdatesBreakdown() throws Exception {
        String md = "{\"type\":\"EVENT_DECOR\",\"bookingMode\":\"REQUEST_FIRST\",\"items\":[],"
                + "\"breakdown\":{\"total\":2000000,\"advance\":1000000,\"balance\":1000000}}";
        String out = StorefrontBookingService.withQuote(md, 2_000_000L, 2_500_000L, "Includes travel");
        var node = JSON.readTree(out);
        assertEquals(2_000_000L, node.path("quote").path("listedPaise").asLong());
        assertEquals(2_500_000L, node.path("quote").path("quotedPaise").asLong());
        assertEquals("Includes travel", node.path("quote").path("note").asText());
        assertEquals(2_500_000L, node.path("breakdown").path("total").asLong());
        assertEquals(250_000L, node.path("breakdown").path("advance").asLong());   // 10%
        assertEquals("EVENT_DECOR", node.path("type").asText());
    }

    @Test
    void quoteFieldsForEvent() {
        String md = StorefrontBookingService.withQuote(
                "{\"bookingMode\":\"REQUEST_FIRST\"}", 2_000_000L, 2_500_000L, null);
        Map<String, Object> f = EventBookingService.storefrontQuoteFields(md);
        assertEquals("REQUEST_FIRST", f.get("bookingMode"));
        assertEquals(true, f.get("quoteChanged"));
        assertFalse(f.containsKey("quoteNote"));
    }

    @Test
    void quoteFieldsDefaultToPayAdvance() {
        assertEquals("PAY_ADVANCE", EventBookingService.storefrontQuoteFields("{\"type\":\"LIVE_MUSIC\"}").get("bookingMode"));
        assertEquals("PAY_ADVANCE", EventBookingService.storefrontQuoteFields(null).get("bookingMode"));
    }

    @Test
    void onlyAnUnpaidUnansweredRequestSaysNobodyReplied() {
        var b = com.safar.services.entity.EventBooking.builder()
                .status(com.safar.services.entity.enums.EventBookingStatus.CANCELLED)
                .cancellationReason(EventBookingService.NO_REPLY_REASON).build();
        assertTrue(EventBookingService.closedWithoutReply(b));
        b.setAdvanceRazorpayPaymentId("pay_1");
        assertFalse(EventBookingService.closedWithoutReply(b), "paid: must not say 'not charged'");
        b.setAdvanceRazorpayPaymentId(null);
        b.setCancellationReason("Customer changed plans");
        assertFalse(EventBookingService.closedWithoutReply(b));
    }
}
