package com.safar.services.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Customer books a specific vendor's storefront items. Prices are NOT accepted
 * from the client — the server prices each line from the vendor's ServiceItem.
 *
 * endDate is the pickup / last day for rentals (inclusive); ignored for
 * single-day services.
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
        String notes
) {
    /**
     * @param choices customer's per-item choices, e.g. for a singer:
     *                genre, sound (WITH | WITHOUT), arrivalTime (HH:mm), songRequests.
     *                Validated + priced server-side against the item (ItemChoices).
     */
    public record Line(UUID itemId, Integer qty, Map<String, String> choices) {
        public Line(UUID itemId, Integer qty) { this(itemId, qty, null); }
    }
}
