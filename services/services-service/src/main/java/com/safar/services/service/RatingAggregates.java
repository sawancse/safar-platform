package com.safar.services.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Running-average math for star ratings: add a new rating, or withdraw one (e.g. booking cancelled). */
public final class RatingAggregates {

    private RatingAggregates() {}

    /** avg is null when count is 0. */
    public record Avg(BigDecimal avg, int count) {}

    public static Avg apply(BigDecimal avg, Integer count, int rating, boolean add, int scale) {
        BigDecimal current = avg != null ? avg : BigDecimal.ZERO;
        int n = count != null ? count : 0;
        BigDecimal total = current.multiply(BigDecimal.valueOf(n));
        int newCount;
        if (add) {
            total = total.add(BigDecimal.valueOf(rating));
            newCount = n + 1;
        } else {
            if (n <= 1) return new Avg(null, 0);
            total = total.subtract(BigDecimal.valueOf(rating));
            newCount = n - 1;
        }
        BigDecimal newAvg = total.divide(BigDecimal.valueOf(newCount), scale, RoundingMode.HALF_UP);
        // Rounding drift on withdraw must never push the average outside 1..5.
        if (newAvg.compareTo(BigDecimal.ONE) < 0) newAvg = BigDecimal.ONE.setScale(scale);
        if (newAvg.compareTo(BigDecimal.valueOf(5)) > 0) newAvg = BigDecimal.valueOf(5).setScale(scale);
        return new Avg(newAvg, newCount);
    }
}
