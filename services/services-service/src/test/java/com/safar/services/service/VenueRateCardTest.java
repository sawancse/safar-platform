package com.safar.services.service;

import com.safar.services.entity.ServiceListingAvailability;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class VenueRateCardTest {

    private static Map<String, Object> card() {
        Map<String, Object> m = new HashMap<>();
        m.put("sessions", List.of("DINNER", "lunch"));
        m.put("rentalPaise", Map.of("LUNCH", 50_000_00, "DINNER", 75_000_00));
        m.put("minGuests", 100);
        m.put("maxGuests", 800);
        m.put("packages", List.of(
                Map.of("name", "Silver Veg", "type", "VEG", "perPlatePaise", 900_00, "includes", "2 starters, 4 mains"),
                Map.of("name", "Gold Veg", "type", "veg", "perPlatePaise", 1_200_00),
                Map.of("id", "nv", "name", "Royal Non-veg", "type", "NON_VEG", "perPlatePaise", 1_500_00)));
        m.put("spaces", List.of(Map.of("name", "Grand Hall", "kind", "indoor", "seated", 500, "floating", 800)));
        return m;
    }

    @Test
    void parsesAndNormalises() {
        VenueRateCard.Card c = VenueRateCard.parse(card());
        assertEquals(List.of("LUNCH", "DINNER"), c.sessions());           // canonical order
        assertEquals(3, c.packages().size());
        assertEquals("p1", c.packages().get(0).id());
        assertEquals("nv", c.packages().get(2).id());                     // valid id kept
        assertEquals("VEG", c.packages().get(1).type());
        assertEquals(900_00L, c.cheapest("VEG"));
        assertEquals(1_500_00L, c.cheapest("NON_VEG"));
        assertFalse(c.cateringOptional());
        assertEquals("INDOOR", c.spaces().get(0).kind());
        // round-trips through the stored map
        assertEquals(c, VenueRateCard.parse(VenueRateCard.toMap(c)));
    }

    @Test
    void estimateUsesMinimumGuarantee() {
        VenueRateCard.Card c = VenueRateCard.parse(card());
        VenueRateCard.Estimate e = VenueRateCard.estimate(c, "DINNER", 60, "p1");
        assertEquals(60, e.guests());
        assertEquals(100, e.billableGuests());
        assertEquals(100 * 900_00L, e.foodPaise());
        assertEquals(75_000_00L, e.rentalPaise());
        assertEquals(100 * 900_00L + 75_000_00L, e.total());

        VenueRateCard.Estimate big = VenueRateCard.estimate(c, "LUNCH", 300, "nv");
        assertEquals(300 * 1_500_00L + 50_000_00L, big.total());
    }

    @Test
    void estimateRejectsBadRequests() {
        VenueRateCard.Card c = VenueRateCard.parse(card());
        assertThrows(IllegalArgumentException.class, () -> VenueRateCard.estimate(c, "FULL_DAY", 200, "p1"));   // not offered
        assertThrows(IllegalArgumentException.class, () -> VenueRateCard.estimate(c, "DINNER", 801, "p1"));     // over capacity
        assertThrows(IllegalArgumentException.class, () -> VenueRateCard.estimate(c, "DINNER", 200, "nope"));   // unknown package
        assertThrows(IllegalArgumentException.class, () -> VenueRateCard.estimate(c, "DINNER", 200, null));     // catering mandatory
    }

    @Test
    void extrasAddTentAndDecorationCost() {
        Map<String, Object> m = card();
        m.put("extras", List.of(
                Map.of("id", "tent", "name", "Waterproof tent", "pricePaise", 60_000_00, "includes", "40x60 ft"),
                Map.of("name", "Stage & decoration", "pricePaise", 25_000_00)));
        VenueRateCard.Card c = VenueRateCard.parse(m);
        assertEquals("x2", c.extras().get(1).id());
        assertEquals(c, VenueRateCard.parse(VenueRateCard.toMap(c)));

        VenueRateCard.Estimate e = VenueRateCard.estimate(c, "DINNER", 100, "p1", List.of("tent", "x2", "tent"));
        assertEquals(85_000_00L, e.extrasPaise());                         // a repeated id is charged once
        assertEquals(100 * 900_00L + 75_000_00L + 85_000_00L, e.total());
        assertEquals(0, VenueRateCard.estimate(c, "DINNER", 100, "p1", null).extrasPaise());
        assertThrows(IllegalArgumentException.class, () -> VenueRateCard.estimate(c, "DINNER", 100, "p1", List.of("gone")));

        assertTrue(VenueRateCard.parse(card()).extras().isEmpty());        // cards saved before extras existed
        m.put("extras", List.of(Map.of("name", "Tent", "pricePaise", 0)));
        assertThrows(IllegalArgumentException.class, () -> VenueRateCard.parse(m));
    }

    @Test
    void venueOnlyWhenCateringOptional() {
        Map<String, Object> m = card();
        m.put("cateringOptional", true);
        VenueRateCard.Estimate e = VenueRateCard.estimate(VenueRateCard.parse(m), "DINNER", 60, null);
        assertEquals(0, e.foodPaise());
        assertEquals(75_000_00L, e.total());
        assertNull(e.packageId());
    }

    @Test
    void noPackagesMeansRentalOnly() {
        Map<String, Object> m = card();
        m.put("packages", List.of());
        VenueRateCard.Card c = VenueRateCard.parse(m);
        assertTrue(c.cateringOptional());

        m.put("rentalPaise", Map.of());
        assertThrows(IllegalArgumentException.class, () -> VenueRateCard.parse(m));   // nothing priced at all
    }

    @Test
    void rejectsInvalidCards() {
        Map<String, Object> m = card();
        m.put("sessions", List.of());
        assertThrows(IllegalArgumentException.class, () -> VenueRateCard.parse(m));

        Map<String, Object> m2 = card();
        m2.put("maxGuests", 50);                                   // below min guarantee
        assertThrows(IllegalArgumentException.class, () -> VenueRateCard.parse(m2));

        Map<String, Object> m3 = card();
        m3.put("packages", List.of(Map.of("name", "Cheap", "type", "VEG", "perPlatePaise", 10_00)));
        assertThrows(IllegalArgumentException.class, () -> VenueRateCard.parse(m3));

        Map<String, Object> m4 = card();
        m4.put("packages", List.of(Map.of("name", "Odd", "type", "JAIN", "perPlatePaise", 900_00)));
        assertThrows(IllegalArgumentException.class, () -> VenueRateCard.parse(m4));

        Map<String, Object> m5 = card();
        m5.put("minGuests", 10.5);
        assertThrows(IllegalArgumentException.class, () -> VenueRateCard.parse(m5));
    }

    // ── Session conflicts (VenueCalendar) ───────────────────

    private static ServiceListingAvailability row(String session, String status) {
        return ServiceListingAvailability.builder().session(session).status(status).build();
    }

    @Test
    void sessionConflicts() {
        assertTrue(VenueCalendar.blocks(row("LUNCH", "BOOKED"), "LUNCH"));
        assertFalse(VenueCalendar.blocks(row("LUNCH", "BOOKED"), "DINNER"));
        assertTrue(VenueCalendar.blocks(row("LUNCH", "BOOKED"), "FULL_DAY"));     // full day needs both
        assertTrue(VenueCalendar.blocks(row("FULL_DAY", "BOOKED"), "DINNER"));
        assertTrue(VenueCalendar.blocks(row(null, "BLACKOUT"), "LUNCH"));         // whole-day blackout
        assertFalse(VenueCalendar.blocks(row(null, "HIGH_DEMAND"), "LUNCH"));
        assertFalse(VenueCalendar.blocks(row("DINNER", "AVAILABLE"), "DINNER"));
    }

    @Test
    void sessionStatus() {
        List<ServiceListingAvailability> rows = List.of(row("LUNCH", "BOOKED"), row(null, "HIGH_DEMAND"));
        assertEquals("BOOKED", VenueCalendar.statusOf(rows, "LUNCH"));
        assertEquals("HIGH_DEMAND", VenueCalendar.statusOf(rows, "DINNER"));
        assertEquals("BOOKED", VenueCalendar.statusOf(rows, "FULL_DAY"));
        assertEquals("BLACKOUT", VenueCalendar.statusOf(List.of(row("DINNER", "BLACKOUT")), "DINNER"));
        assertEquals("AVAILABLE", VenueCalendar.statusOf(List.of(), "DINNER"));
    }

    @Test
    void sessionOfReadsVenueBookings() {
        assertEquals("DINNER", VenueBookingService.sessionOf("{\"type\":\"VENUE\",\"venue\":{\"session\":\"DINNER\"}}"));
        assertNull(VenueBookingService.sessionOf("{\"type\":\"DRIVER_HIRE\",\"venue\":{\"session\":\"DINNER\"}}"));
        assertNull(VenueBookingService.sessionOf("not json"));
        assertNull(VenueBookingService.sessionOf(null));
    }
}
