package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.ServiceItem;

import java.util.Locale;

/**
 * What an item's price is "per". Carpenters and interior designers mostly charge by
 * area or length (wardrobe ₹250 / sq ft, kitchen counter ₹1,800 / running ft), so the
 * customer enters an approximate size and the estimate is rate × size. The vendor
 * measures at the site visit and sends the final quote.
 *
 * Stored in the item's options JSON as {@code options.priceUnit}; missing or unknown → JOB.
 * The booking line's {@code qty} carries the size for SQFT / RFT, or the count for JOB / PIECE.
 */
public enum PriceUnit {
    JOB("job", 50),
    PIECE("piece", 50),
    SQFT("sq ft", 10_000),
    RFT("running ft", 2_000);

    private static final ObjectMapper JSON = new ObjectMapper();

    private final String label;
    private final int maxQty;

    PriceUnit(String label, int maxQty) {
        this.label = label;
        this.maxQty = maxQty;
    }

    public String label() { return label; }

    /** Largest qty (count or size) a single booking line may ask for. */
    public int maxQty() { return maxQty; }

    /** True when qty is a measurement (area or length), not a count. */
    public boolean measured() { return this == SQFT || this == RFT; }

    public static PriceUnit parse(String raw) {
        if (raw == null || raw.isBlank()) return JOB;
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return JOB;
        }
    }

    public static PriceUnit of(ServiceItem item) {
        if (item == null || item.getOptionsJson() == null || item.getOptionsJson().isBlank()) return JOB;
        try {
            return parse(JSON.readTree(item.getOptionsJson()).path("priceUnit").asText(null));
        } catch (Exception e) {
            return JOB;
        }
    }

    /**
     * The unit that applies when booking: sq ft / running ft only count for site-visit
     * types (carpenter, interior designer), where the vendor re-measures before any money
     * moves. Elsewhere a measured unit falls back to JOB.
     */
    public static PriceUnit forBooking(ServiceItem item, String listingServiceType) {
        PriceUnit u = of(item);
        return u.measured() && !SiteVisitRules.isSiteVisitType(listingServiceType) ? JOB : u;
    }

    /** Error text for a qty outside 1..maxQty, worded for counts or sizes. */
    public String outOfRange(String title) {
        return measured()
                ? "Size for \"" + title + "\" must be between 1 and " + String.format("%,d", maxQty) + " " + label
                : "Quantity for \"" + title + "\" must be between 1 and " + maxQty;
    }
}
