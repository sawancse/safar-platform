package com.safar.services.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StorefrontEventFieldsTest {

    @Test
    void itemsSummary_includesChoices() {
        String md = """
                {"type":"LIVE_MUSIC","source":"STOREFRONT","items":[
                  {"label":"Wedding sangeet","qty":1,"choices":{"genre":"Sufi","sound":"WITH","arrivalTime":"18:30"}},
                  {"label":"Dhol","qty":2,"choices":{"sound":"WITHOUT"}},
                  {"label":"Mic","qty":1}]}""";
        assertThat(EventBookingService.storefrontItemsSummary(md))
                .isEqualTo("Wedding sangeet ×1 (Sufi, with sound, arrive 18:30); Dhol ×2 (no sound equipment); Mic ×1");
    }

    @Test
    void itemsSummary_emptyForNonStorefrontOrGarbage() {
        assertThat(EventBookingService.storefrontItemsSummary(null)).isEmpty();
        assertThat(EventBookingService.storefrontItemsSummary("{\"type\":\"LIVE_MUSIC\",\"genre\":\"x\"}")).isEmpty();
        assertThat(EventBookingService.storefrontItemsSummary("not json")).isEmpty();
    }
}
