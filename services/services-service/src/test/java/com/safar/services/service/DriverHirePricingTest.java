package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DriverHirePricingTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static String md(Map<String, Object> m) throws Exception {
        return JSON.writeValueAsString(m);
    }

    @Test
    void localFourHoursIsTheBaseRate() throws Exception {
        var p = DriverHirePricing.price(md(Map.of("type", "DRIVER_HIRE", "mode", "LOCAL", "count", 1, "hours", 4,
                "carType", "SEDAN", "transmission", "MANUAL")), "10:00");
        assertThat(p.breakdown().service()).isEqualTo(59_900);
        assertThat(p.breakdown().gst()).isEqualTo(10_782);
        assertThat(p.breakdown().total()).isEqualTo(70_682);
        assertThat(p.breakdown().advance()).isEqualTo(42_409);
        assertThat(p.breakdown().balance()).isEqualTo(70_682 - 42_409);
    }

    @Test
    void localExtraHoursNightAndLuxury() throws Exception {
        // 2 drivers, 8 hrs from 18:00 (ends 02:00 -> night), luxury car
        var p = DriverHirePricing.price(md(Map.of("type", "DRIVER_HIRE", "mode", "LOCAL", "count", 2, "hours", 8,
                "carType", "LUXURY", "transmission", "AUTOMATIC")), "18:00");
        long fee = (59_900 + 4 * 12_500) * 2;               // 219,800
        assertThat(p.breakdown().driverFee()).isEqualTo(fee);
        assertThat(p.breakdown().luxurySurcharge()).isEqualTo(fee * 25 / 100);
        assertThat(p.breakdown().nightCharges()).isEqualTo(2 * 20_000);
    }

    @Test
    void outstationChargesPerDayPlusNightsAway() throws Exception {
        var p = DriverHirePricing.price(md(Map.of("type", "DRIVER_HIRE", "mode", "OUTSTATION", "count", 1, "days", 3,
                "destination", "Mysuru", "carType", "SUV", "transmission", "MANUAL", "hours", 99)), "06:00");
        assertThat(p.breakdown().driverFee()).isEqualTo(3 * 129_900);
        assertThat(p.breakdown().nightCharges()).isEqualTo(2 * 30_000);
        assertThat(p.menuDescription()).doesNotContain("\"hours\"");
    }

    @Test
    void clientBreakdownIsReplaced() throws Exception {
        var p = DriverHirePricing.price(md(Map.of("type", "DRIVER_HIRE", "mode", "LOCAL", "count", 1, "hours", 4,
                "carType", "SEDAN", "transmission", "MANUAL",
                "breakdown", Map.of("total", 100, "advance", 60))), "10:00");
        assertThat(p.breakdown().total()).isEqualTo(70_682);
        assertThat(p.menuDescription()).contains("\"total\":70682");
    }

    @Test
    void rejectsOutOfRangeInput() throws Exception {
        assertThatThrownBy(() -> DriverHirePricing.price(md(Map.of("mode", "LOCAL", "count", 1, "hours", 2,
                "carType", "SEDAN", "transmission", "MANUAL")), "10:00"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DriverHirePricing.price(md(Map.of("mode", "LOCAL", "count", 11, "hours", 4,
                "carType", "SEDAN", "transmission", "MANUAL")), "10:00"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DriverHirePricing.price(md(Map.of("mode", "OUTSTATION", "count", 1, "days", 2,
                "carType", "SEDAN", "transmission", "MANUAL")), "10:00"))
                .hasMessageContaining("destination");
        assertThatThrownBy(() -> DriverHirePricing.price(md(Map.of("mode", "LOCAL", "count", 1, "hours", 4,
                "carType", "TRUCK", "transmission", "MANUAL")), "10:00"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nightShiftDetection() {
        assertThat(DriverHirePricing.isNightShift("10:00", 12)).isFalse();   // ends 22:00 exactly
        assertThat(DriverHirePricing.isNightShift("10:00", 13)).isTrue();
        assertThat(DriverHirePricing.isNightShift("05:00", 4)).isTrue();
        assertThat(DriverHirePricing.isNightShift(null, 4)).isFalse();
    }
}
