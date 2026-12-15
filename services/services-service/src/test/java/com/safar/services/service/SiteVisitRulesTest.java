package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** V44 carpentry / interiors: job details, site-visit scheduling and per-type quote rules. */
class SiteVisitRulesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);

    @Test
    void onlyCarpenterAndInteriorDesignerAreSiteVisitTypes() {
        assertTrue(SiteVisitRules.isSiteVisitType("CARPENTER"));
        assertTrue(SiteVisitRules.isSiteVisitType("INTERIOR_DESIGNER"));
        assertFalse(SiteVisitRules.isSiteVisitType("TENT_HOUSE"));
        assertFalse(SiteVisitRules.isSiteVisitType("MAKEUP_ARTIST"));
        assertFalse(SiteVisitRules.isSiteVisitType(null));
    }

    // ── job details ──

    @Test
    void cleanJobKeepsKnownFieldsAndDropsTheRest() {
        Map<String, Object> raw = new HashMap<>();
        raw.put("propertyType", "apartment");
        raw.put("bhk", "3");
        raw.put("workTypes", List.of(" Wardrobe ", "Wardrobe", "", "TV unit"));
        raw.put("budget", "anything");             // unknown key
        Map<String, Object> job = SiteVisitRules.cleanJob(raw);
        assertEquals("APARTMENT", job.get("propertyType"));
        assertEquals(3, job.get("bhk"));
        assertEquals(List.of("Wardrobe", "TV unit"), job.get("workTypes"));
        assertFalse(job.containsKey("budget"));
    }

    @Test
    void cleanJobReturnsNullWhenEmpty() {
        assertNull(SiteVisitRules.cleanJob(null));
        assertNull(SiteVisitRules.cleanJob(Map.of()));
        assertNull(SiteVisitRules.cleanJob(Map.of("propertyType", " ", "workTypes", List.of())));
    }

    @Test
    void cleanJobRejectsBadValues() {
        assertThrows(IllegalArgumentException.class, () -> SiteVisitRules.cleanJob(Map.of("propertyType", "CASTLE")));
        assertThrows(IllegalArgumentException.class, () -> SiteVisitRules.cleanJob(Map.of("bhk", 11)));
        assertThrows(IllegalArgumentException.class, () -> SiteVisitRules.cleanJob(Map.of("bhk", -1)));
        assertThrows(IllegalArgumentException.class, () -> SiteVisitRules.cleanJob(Map.of("bhk", "two")));
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 11; i++) many.add("work " + i);
        assertThrows(IllegalArgumentException.class, () -> SiteVisitRules.cleanJob(Map.of("workTypes", many)));
    }

    @Test
    void longWorkTypesAreCut() {
        Map<String, Object> job = SiteVisitRules.cleanJob(Map.of("workTypes", List.of("x".repeat(80))));
        assertEquals(40, ((List<?>) job.get("workTypes")).get(0).toString().length());
    }

    @Test
    void jobDescriptionIsRequired() {
        assertThrows(IllegalArgumentException.class, () -> SiteVisitRules.requireJobDescription(null));
        assertThrows(IllegalArgumentException.class, () -> SiteVisitRules.requireJobDescription("  fix it  "));
        assertDoesNotThrow(() -> SiteVisitRules.requireJobDescription("Two 7-ft sliding wardrobes"));
    }

    // ── site visit ──

    @Test
    void visitDateAndTimeBounds() {
        assertDoesNotThrow(() -> SiteVisitRules.validateVisit(TODAY, "09:30", TODAY));
        assertDoesNotThrow(() -> SiteVisitRules.validateVisit(TODAY.plusDays(60), "23:59", TODAY));
        assertThrows(IllegalArgumentException.class, () -> SiteVisitRules.validateVisit(null, "10:00", TODAY));
        assertThrows(IllegalArgumentException.class, () -> SiteVisitRules.validateVisit(TODAY.minusDays(1), "10:00", TODAY));
        assertThrows(IllegalArgumentException.class, () -> SiteVisitRules.validateVisit(TODAY.plusDays(61), "10:00", TODAY));
        assertThrows(IllegalArgumentException.class, () -> SiteVisitRules.validateVisit(TODAY, "24:00", TODAY));
        assertThrows(IllegalArgumentException.class, () -> SiteVisitRules.validateVisit(TODAY, "9:30", TODAY));
        assertThrows(IllegalArgumentException.class, () -> SiteVisitRules.validateVisit(TODAY, null, TODAY));
    }

    @Test
    void quoteIsDueThreeDaysAfterTheVisitAtMidnightIst() {
        OffsetDateTime due = SiteVisitRules.quoteDueBy(LocalDate.of(2026, 12, 17));
        assertEquals(LocalDate.of(2026, 12, 20), due.toLocalDate());
        assertEquals(23, due.getHour());
        assertEquals(59, due.getMinute());
        assertEquals(ZoneOffset.ofHoursMinutes(5, 30), due.getOffset());
    }

    @Test
    void workStartDateBounds() {
        assertDoesNotThrow(() -> SiteVisitRules.validateStartDate(null, TODAY));
        assertDoesNotThrow(() -> SiteVisitRules.validateStartDate(TODAY.plusDays(365), TODAY));
        assertThrows(IllegalArgumentException.class, () -> SiteVisitRules.validateStartDate(TODAY.minusDays(1), TODAY));
        assertThrows(IllegalArgumentException.class, () -> SiteVisitRules.validateStartDate(TODAY.plusDays(366), TODAY));
    }

    // ── quote rules ──

    @Test
    void siteVisitTypesHaveNoMultipleCapButNeedANoteWhenThePriceChanges() {
        // "from ₹15,000" wardrobe, quoted ₹1,20,000 after measuring (8×)
        assertDoesNotThrow(() -> SiteVisitRules.checkQuote("CARPENTER", 1_500_000L, 12_000_000L, "2 wardrobes, 7 ft, HDHMR + laminate"));
        assertThrows(IllegalArgumentException.class,
                () -> SiteVisitRules.checkQuote("CARPENTER", 1_500_000L, 12_000_000L, null));
        assertThrows(IllegalArgumentException.class,
                () -> SiteVisitRules.checkQuote("INTERIOR_DESIGNER", 1_500_000L, 12_000_000L, "  "));
        // same price: no note needed
        assertDoesNotThrow(() -> SiteVisitRules.checkQuote("CARPENTER", 1_500_000L, 1_500_000L, null));
    }

    @Test
    void siteVisitQuotesAreCappedAt25Lakh() {
        assertEquals(250_000_000L, SiteVisitRules.MAX_QUOTE_PAISE);
        assertDoesNotThrow(() -> SiteVisitRules.checkQuote("INTERIOR_DESIGNER", 50_000_000L, 250_000_000L, "3BHK full home"));
        assertThrows(IllegalArgumentException.class,
                () -> SiteVisitRules.checkQuote("INTERIOR_DESIGNER", 50_000_000L, 250_000_100L, "3BHK full home"));
        assertThrows(IllegalArgumentException.class,
                () -> SiteVisitRules.checkQuote("CARPENTER", 100_000L, 99L, "too low"));
    }

    @Test
    void otherTypesKeepTheFiveTimesCap() {
        assertDoesNotThrow(() -> SiteVisitRules.checkQuote("EVENT_DECOR", 2_000_000L, 10_000_000L, null));
        assertThrows(IllegalArgumentException.class,
                () -> SiteVisitRules.checkQuote("TENT_HOUSE", 2_000_000L, 10_000_100L, "bigger tent"));
        assertThrows(IllegalArgumentException.class,
                () -> SiteVisitRules.checkQuote(null, 2_000_000L, 50L, null));
    }

    // ── booking JSON ──

    @Test
    void withMdFieldKeepsExistingKeys() throws Exception {
        Map<String, Object> visit = new LinkedHashMap<>();
        visit.put("date", "2026-12-17");
        visit.put("time", "11:00");
        visit.put("note", "I'll call 30 min before");
        String md = StorefrontBookingService.withMdField(
                "{\"type\":\"CARPENTER\",\"bookingMode\":\"REQUEST_FIRST\",\"job\":{\"bhk\":2}}", "siteVisit", visit);
        var node = JSON.readTree(md);
        assertEquals("CARPENTER", node.path("type").asText());
        assertEquals(2, node.path("job").path("bhk").asInt());
        assertEquals("2026-12-17", node.path("siteVisit").path("date").asText());

        Map<String, Object> f = EventBookingService.storefrontQuoteFields(
                StorefrontBookingService.withMdField(md, "workStartDate", "2026-12-22"));
        assertEquals("REQUEST_FIRST", f.get("bookingMode"));
        assertEquals("2026-12-17", f.get("siteVisitDate"));
        assertEquals("11:00", f.get("siteVisitTime"));
        assertEquals("I'll call 30 min before", f.get("siteVisitNote"));
        assertEquals("2026-12-22", f.get("workStartDate"));
    }

    @Test
    void withMdFieldStartsFromScratchOnBadJson() throws Exception {
        var node = JSON.readTree(StorefrontBookingService.withMdField("not json", "workStartDate", "2026-12-22"));
        assertEquals("2026-12-22", node.path("workStartDate").asText());
    }
}
