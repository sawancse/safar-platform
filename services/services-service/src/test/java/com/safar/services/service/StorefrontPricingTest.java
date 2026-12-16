package com.safar.services.service;

import com.safar.services.entity.ServiceItem;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StorefrontPricingTest {

    private static ServiceItem item(String title, long paise, String status) {
        ServiceItem i = new ServiceItem();
        i.setId(UUID.randomUUID());
        i.setTitle(title);
        i.setBasePricePaise(paise);
        i.setStatus(status);
        return i;
    }

    private static Map<UUID, ServiceItem> byId(ServiceItem... items) {
        Map<UUID, ServiceItem> m = new LinkedHashMap<>();
        for (ServiceItem i : items) m.put(i.getId(), i);
        return m;
    }

    @Test
    void rentalDays_isInclusiveMinOne() {
        LocalDate d = LocalDate.of(2026, 12, 1);
        assertThat(StorefrontPricing.rentalDays(d, d)).isEqualTo(1);
        assertThat(StorefrontPricing.rentalDays(d, d.plusDays(2))).isEqualTo(3);
        assertThat(StorefrontPricing.rentalDays(d, d.minusDays(1))).isEqualTo(1);
        assertThat(StorefrontPricing.rentalDays(null, d)).isEqualTo(1);
    }

    @Test
    void quote_pricesFromServerItems_qtyTimesDays_withCommission() {
        ServiceItem oven = item("oven", 50_000, "ACTIVE");      // ₹500/day
        ServiceItem kadai = item("kadai", 25_000, "ACTIVE");    // ₹250/day
        Map<UUID, Integer> req = new LinkedHashMap<>();
        req.put(oven.getId(), 1);
        req.put(kadai.getId(), 2);

        StorefrontPricing.Quote q = StorefrontPricing.quote(req, byId(oven, kadai), 3, new BigDecimal("18.00"));

        // (500×1 + 250×2) × 3 days = ₹3,000
        assertThat(q.totalPaise()).isEqualTo(300_000);
        assertThat(q.advancePaise()).isEqualTo(30_000);         // 10% advance
        assertThat(q.balancePaise()).isEqualTo(270_000);
        assertThat(q.platformFeePaise()).isEqualTo(54_000);     // 18%
        assertThat(q.vendorPayoutPaise()).isEqualTo(246_000);
        assertThat(q.lines()).hasSize(2);
        assertThat(q.lines().get(1).linePaise()).isEqualTo(150_000);
    }

    @Test
    void quote_rejectsUnknownPausedAndBadQuantities() {
        ServiceItem oven = item("oven", 50_000, "ACTIVE");
        ServiceItem paused = item("grill", 60_000, "PAUSED");
        Map<UUID, ServiceItem> items = byId(oven, paused);

        assertThatThrownBy(() -> StorefrontPricing.quote(Map.of(UUID.randomUUID(), 1), items, 1, BigDecimal.TEN))
                .hasMessageContaining("not found");
        assertThatThrownBy(() -> StorefrontPricing.quote(Map.of(paused.getId(), 1), items, 1, BigDecimal.TEN))
                .hasMessageContaining("not available");
        assertThatThrownBy(() -> StorefrontPricing.quote(Map.of(oven.getId(), 0), items, 1, BigDecimal.TEN))
                .hasMessageContaining("between 1 and");
        assertThatThrownBy(() -> StorefrontPricing.quote(Map.of(oven.getId(), 51), items, 1, BigDecimal.TEN))
                .hasMessageContaining("between 1 and");
        assertThatThrownBy(() -> StorefrontPricing.quote(Map.of(), items, 1, BigDecimal.TEN))
                .hasMessageContaining("at least one item");
    }

    @Test
    void merge_sumsDuplicateItemIds() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        Map<UUID, Integer> m = StorefrontPricing.merge(Arrays.asList(a, b, a, null), Arrays.asList(1, 2, 3, 9));
        assertThat(m).containsEntry(a, 4).containsEntry(b, 2).hasSize(2);
        assertThat(List.copyOf(m.keySet())).containsExactly(a, b);
    }
}
