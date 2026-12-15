package com.safar.services.service;

import com.safar.services.entity.ServiceItem;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PriceUnitTest {

    private static ServiceItem item(String title, long paise, String optionsJson) {
        ServiceItem i = new ServiceItem();
        i.setId(UUID.randomUUID());
        i.setTitle(title);
        i.setBasePricePaise(paise);
        i.setStatus("ACTIVE");
        i.setOptionsJson(optionsJson);
        return i;
    }

    private static StorefrontPricing.Quote quote(String type, ServiceItem item, int qty) {
        Map<UUID, ServiceItem> items = new LinkedHashMap<>();
        items.put(item.getId(), item);
        return StorefrontPricing.quote(Map.of(item.getId(), qty), items, 1, BigDecimal.TEN, type, Map.of());
    }

    @Test
    void readsUnitFromOptions_defaultsToJob() {
        assertThat(PriceUnit.of(item("a", 1, null))).isEqualTo(PriceUnit.JOB);
        assertThat(PriceUnit.of(item("a", 1, "{\"priceUnit\":\"sqft\"}"))).isEqualTo(PriceUnit.SQFT);
        assertThat(PriceUnit.of(item("a", 1, "{\"priceUnit\":\"RFT\"}"))).isEqualTo(PriceUnit.RFT);
        assertThat(PriceUnit.of(item("a", 1, "{\"priceUnit\":\"PER_ACRE\"}"))).isEqualTo(PriceUnit.JOB);
        assertThat(PriceUnit.of(item("a", 1, "not json"))).isEqualTo(PriceUnit.JOB);
    }

    @Test
    void carpenterSqftItem_pricesRateTimesArea() {
        ServiceItem wardrobe = item("Wardrobe", 25_000, "{\"priceUnit\":\"SQFT\"}"); // ₹250 / sq ft
        StorefrontPricing.Quote q = quote("CARPENTER", wardrobe, 120);
        assertThat(q.totalPaise()).isEqualTo(3_000_000);  // ₹30,000
        assertThat(q.lines().get(0).priceUnit()).isEqualTo("SQFT");
        assertThat(q.lines().get(0).qty()).isEqualTo(120);
    }

    @Test
    void sqftAllowsLargeAreas_butNotAboveTheCap() {
        ServiceItem floor = item("Wall panelling", 10_000, "{\"priceUnit\":\"SQFT\"}");
        assertThat(quote("INTERIOR_DESIGNER", floor, 10_000).totalPaise()).isEqualTo(100_000_000);
        assertThatThrownBy(() -> quote("INTERIOR_DESIGNER", floor, 10_001))
                .hasMessageContaining("Size for \"Wall panelling\" must be between 1 and 10,000 sq ft");
    }

    @Test
    void runningFeetCapIs2000() {
        ServiceItem counter = item("Kitchen counter", 180_000, "{\"priceUnit\":\"RFT\"}");
        assertThat(quote("CARPENTER", counter, 24).totalPaise()).isEqualTo(4_320_000);
        assertThatThrownBy(() -> quote("CARPENTER", counter, 2_001)).hasMessageContaining("running ft");
    }

    @Test
    void measuredUnitIgnoredOutsideSiteVisitTypes() {
        // A cake can't become "per sq ft" to slip past the quantity cap
        ServiceItem cake = item("Cake", 150_000, "{\"priceUnit\":\"SQFT\"}");
        assertThat(PriceUnit.forBooking(cake, "CAKE_DESIGNER")).isEqualTo(PriceUnit.JOB);
        assertThatThrownBy(() -> quote("CAKE_DESIGNER", cake, 51)).hasMessageContaining("Quantity");
        assertThat(quote("CAKE_DESIGNER", cake, 2).lines().get(0).priceUnit()).isEqualTo("JOB");
    }

    @Test
    void perPieceKeepsTheCountCap() {
        ServiceItem door = item("Door", 800_000, "{\"priceUnit\":\"PIECE\"}");
        assertThat(quote("CARPENTER", door, 3).totalPaise()).isEqualTo(2_400_000);
        assertThatThrownBy(() -> quote("CARPENTER", door, 51)).hasMessageContaining("Quantity for \"Door\"");
    }
}
