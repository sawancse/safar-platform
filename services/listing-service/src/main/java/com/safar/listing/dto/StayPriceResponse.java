package com.safar.listing.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What a stay costs per room once the host's pricing rules are applied, night by night.
 * Booking-service charges these totals and the website shows them, so the two always agree.
 */
public record StayPriceResponse(
        UUID listingId,
        LocalDate checkIn,
        LocalDate checkOut,
        Price listing,
        Map<UUID, Price> roomTypes
) {
    /** totalPaise = sum of the nights for ONE room; basePaise = the same nights without rules. */
    public record Price(long basePricePaise, long basePaise, long totalPaise, List<Night> nights) {}

    /** ruleName is null when no rule matched that night. */
    public record Night(LocalDate date, long pricePaise, String ruleName) {}
}
