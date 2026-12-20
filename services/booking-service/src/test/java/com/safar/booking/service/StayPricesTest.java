package com.safar.booking.service;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StayPricesTest {

    private static final UUID DELUXE = UUID.randomUUID();
    private final StayPrices prices = new StayPrices(570_000, Map.of(DELUXE, 760_000L));

    @Test
    void usesRulePricesPerRoomType() {
        assertEquals(570_000, StayPrices.nightly(prices, null, 300_000, 2));
        assertEquals(760_000, StayPrices.nightly(prices, DELUXE, 400_000, 2));
    }

    @Test
    void fallsBackToBasePriceWhenRoomIsNotPriced() {
        assertEquals(800_000, StayPrices.nightly(prices, UUID.randomUUID(), 400_000, 2));
        assertEquals(800_000, StayPrices.nightly(null, DELUXE, 400_000, 2));
    }

    @Test
    void hourlyMultipliesTheDaysRate() {
        StayPrices day = new StayPrices(90_000, Map.of());
        assertEquals(270_000, StayPrices.hourly(day, null, 100_000, 3));
        assertEquals(300_000, StayPrices.hourly(null, null, 100_000, 3));
    }
}
