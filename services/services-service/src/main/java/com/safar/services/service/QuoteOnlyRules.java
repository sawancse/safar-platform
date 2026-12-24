package com.safar.services.service;

import com.safar.services.entity.ServiceItem;

import java.util.Collection;
import java.util.Set;

/**
 * "Request a quote" on a storefront with no listed items: the customer describes the job,
 * nothing is priced, and the vendor answers with a quote (StorefrontBookingService.accept).
 */
final class QuoteOnlyRules {

    private QuoteOnlyRules() {}

    /** These have their own booking pages and prices. */
    private static final Set<String> OWN_FLOW = Set.of("DRIVER_HIRE", "VENUE");

    static void check(String serviceType, Collection<ServiceItem> items, String notes) {
        boolean hasItems = items.stream().anyMatch(i -> "ACTIVE".equals(i.getStatus()));
        if (hasItems || OWN_FLOW.contains(serviceType)) {
            throw new IllegalArgumentException("Add at least one item to book");
        }
        if (notes == null || notes.trim().length() < SiteVisitRules.MIN_NOTES_CHARS) {
            throw new IllegalArgumentException("Describe what you need in a sentence or two, so the vendor can give you a price");
        }
    }
}
