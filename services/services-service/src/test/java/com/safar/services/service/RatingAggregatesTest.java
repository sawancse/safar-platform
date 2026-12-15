package com.safar.services.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class RatingAggregatesTest {

    @Test
    void firstRating() {
        var r = RatingAggregates.apply(null, null, 4, true, 2);
        assertEquals(new BigDecimal("4.00"), r.avg());
        assertEquals(1, r.count());
    }

    @Test
    void addThenWithdrawRestoresAverage() {
        var r = RatingAggregates.apply(new BigDecimal("4.50"), 2, 3, true, 2);   // 5,4,3
        assertEquals(new BigDecimal("4.00"), r.avg());
        assertEquals(3, r.count());
        var back = RatingAggregates.apply(r.avg(), r.count(), 3, false, 2);
        assertEquals(new BigDecimal("4.50"), back.avg());
        assertEquals(2, back.count());
    }

    @Test
    void withdrawingTheOnlyRatingClears() {
        var r = RatingAggregates.apply(new BigDecimal("4.00"), 1, 4, false, 2);
        assertNull(r.avg());
        assertEquals(0, r.count());
        var none = RatingAggregates.apply(null, 0, 4, false, 2);
        assertNull(none.avg());
        assertEquals(0, none.count());
    }

    @Test
    void chefScaleOneDecimal() {
        var r = RatingAggregates.apply(BigDecimal.valueOf(4.7), 3, 5, true, 1);
        assertEquals(new BigDecimal("4.8"), r.avg());
    }

    @Test
    void withdrawClampsRoundingDrift() {
        var r = RatingAggregates.apply(new BigDecimal("1.00"), 2, 5, false, 2);  // drifted data
        assertEquals(new BigDecimal("1.00"), r.avg());
    }
}
