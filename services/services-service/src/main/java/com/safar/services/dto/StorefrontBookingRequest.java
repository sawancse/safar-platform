package com.safar.services.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Customer books a specific vendor's storefront items. Prices are NOT accepted
 * from the client — the server prices each line from the vendor's ServiceItem.
 *
 * endDate is the pickup / last day for rentals and the tent removal day for
 * tent houses (inclusive); ignored for single-day services.
 */
public record StorefrontBookingRequest(
        List<Line> items,
        LocalDate startDate,
        LocalDate endDate,
        String eventTime,
        String venueAddress,
        String city,
        String pincode,
        String customerName,
        String customerPhone,
        String customerEmail,
        String notes,
        String occasion,                    // optional: HALDI, MEHENDI, WEDDING, … (EventDetails.OCCASIONS)
        List<String> functions,             // TENT_HOUSE: functions the tent is for
        Map<String, Object> site,           // TENT_HOUSE: siteType, groundType, areaSqft, guests, power
        Map<String, Object> job             // CARPENTER / INTERIOR_DESIGNER: propertyType, bhk, workTypes (SiteVisitRules)
) {
    public StorefrontBookingRequest(List<Line> items, LocalDate startDate, LocalDate endDate, String eventTime,
                                    String venueAddress, String city, String pincode, String customerName,
                                    String customerPhone, String customerEmail, String notes) {
        this(items, startDate, endDate, eventTime, venueAddress, city, pincode, customerName,
                customerPhone, customerEmail, notes, null, null, null, null);
    }

    public StorefrontBookingRequest(List<Line> items, LocalDate startDate, LocalDate endDate, String eventTime,
                                    String venueAddress, String city, String pincode, String customerName,
                                    String customerPhone, String customerEmail, String notes, String occasion,
                                    List<String> functions, Map<String, Object> site) {
        this(items, startDate, endDate, eventTime, venueAddress, city, pincode, customerName,
                customerPhone, customerEmail, notes, occasion, functions, site, null);
    }

    /**
     * @param choices customer's per-item choices, e.g. for a singer:
     *                genre, sound (WITH | WITHOUT), arrivalTime (HH:mm), songRequests.
     *                Validated + priced server-side against the item (ItemChoices).
     */
    public record Line(UUID itemId, Integer qty, Map<String, String> choices) {
        public Line(UUID itemId, Integer qty) { this(itemId, qty, null); }
    }
}
