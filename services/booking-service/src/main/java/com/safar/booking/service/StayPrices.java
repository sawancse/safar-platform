package com.safar.booking.service;

import java.util.Map;
import java.util.UUID;

/** One-room totals for the requested dates after the host's pricing rules, from listing-service. */
public record StayPrices(long listingTotalPaise, Map<UUID, Long> roomTypeTotalsPaise) {

    /** Total for one room of this type (null = the listing itself), or the fallback if it isn't priced. */
    long totalFor(UUID roomTypeId, long fallbackPaise) {
        if (roomTypeId == null) return listingTotalPaise > 0 ? listingTotalPaise : fallbackPaise;
        Long total = roomTypeTotalsPaise.get(roomTypeId);
        return total != null && total > 0 ? total : fallbackPaise;
    }

    /** Nightly stays: the summed nights. No prices = plain base price for every night. */
    static long nightly(StayPrices prices, UUID roomTypeId, long baseRate, long nights) {
        long plain = baseRate * nights;
        return prices == null ? plain : prices.totalFor(roomTypeId, plain);
    }

    /** Hourly stays: prices were asked for the single booking day, so the total is the hourly rate. */
    static long hourly(StayPrices prices, UUID roomTypeId, long baseRate, long hours) {
        return (prices == null ? baseRate : prices.totalFor(roomTypeId, baseRate)) * hours;
    }
}
