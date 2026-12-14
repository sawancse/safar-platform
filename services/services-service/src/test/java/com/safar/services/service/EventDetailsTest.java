package com.safar.services.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventDetailsTest {

    @Test
    void occasionIsOptionalAndNormalised() {
        assertThat(EventDetails.occasion(null)).isNull();
        assertThat(EventDetails.occasion("  ")).isNull();
        assertThat(EventDetails.occasion("haldi")).isEqualTo("HALDI");
        assertThat(EventDetails.occasion("shadi ka ghar")).isEqualTo("SHADI_KA_GHAR");
        assertThatThrownBy(() -> EventDetails.occasion("TOGA_PARTY")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tentFunctionsRequiredDedupedAndKnown() {
        assertThat(EventDetails.tentFunctions(Arrays.asList("haldi", "WEDDING", "Haldi", null, " ")))
                .containsExactly("HALDI", "WEDDING");
        assertThatThrownBy(() -> EventDetails.tentFunctions(List.of())).hasMessageContaining("Pick the functions");
        assertThatThrownBy(() -> EventDetails.tentFunctions(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EventDetails.tentFunctions(List.of("BIRTHDAY"))).hasMessageContaining("Unknown function");
    }

    @Test
    void tentSiteNeedsSiteTypeAndValidatesTheRest() {
        Map<String, Object> raw = new HashMap<>();
        raw.put("siteType", "lawn");
        raw.put("groundType", "GRASS");
        raw.put("power", "need_generator");
        raw.put("areaSqft", "3000");
        raw.put("guests", 400);
        raw.put("junk", "dropped");
        Map<String, Object> site = EventDetails.tentSite(raw);
        assertThat(site).containsEntry("siteType", "LAWN").containsEntry("groundType", "GRASS")
                .containsEntry("power", "NEED_GENERATOR").containsEntry("areaSqft", 3000)
                .containsEntry("guests", 400).doesNotContainKey("junk");

        assertThatThrownBy(() -> EventDetails.tentSite(Map.of())).hasMessageContaining("where the tent goes");
        assertThatThrownBy(() -> EventDetails.tentSite(Map.of("siteType", "MOON"))).hasMessageContaining("site type");
        assertThatThrownBy(() -> EventDetails.tentSite(Map.of("siteType", "HOME", "areaSqft", "big")))
                .hasMessageContaining("must be a number");
        assertThatThrownBy(() -> EventDetails.tentSite(Map.of("siteType", "HOME", "areaSqft", 10)))
                .hasMessageContaining("Area");
        assertThatThrownBy(() -> EventDetails.tentSite(Map.of("siteType", "HOME", "guests", 0)))
                .hasMessageContaining("Guests");
    }

    @Test
    void tentDaysChargesOnlyDaysBeyondIncluded() {
        LocalDate d = LocalDate.of(2027, 2, 10);
        // 4 days, 2 included, ₹3,000 per extra day → 2 × ₹3,000
        EventDetails.TentDays t = EventDetails.tentDays(d, d.plusDays(3), 2, 3000);
        assertThat(t.days()).isEqualTo(4);
        assertThat(t.extraDays()).isEqualTo(2);
        assertThat(t.extraPaise()).isEqualTo(600_000L);

        // within included days, or vendor set no extra-day rate → nothing extra
        assertThat(EventDetails.tentDays(d, d.plusDays(1), 2, 3000).extraPaise()).isZero();
        assertThat(EventDetails.tentDays(d, d.plusDays(3), 2, null).extraPaise()).isZero();
        // no included days set → 1 day included
        assertThat(EventDetails.tentDays(d, d.plusDays(2), null, 1000).extraDays()).isEqualTo(2);

        assertThatThrownBy(() -> EventDetails.tentDays(d, d.plusDays(10), 2, 1000))
                .hasMessageContaining("at most 10 days");
    }

    @Test
    void tentDetailsRecordsExtraDaysOnlyWhenCharged() {
        LocalDate d = LocalDate.of(2027, 2, 10);
        Map<String, Object> t = StorefrontBookingService.tentDetails(List.of("HALDI"), Map.of("siteType", "HOME"),
                d, d.plusDays(2), EventDetails.tentDays(d, d.plusDays(2), 1, 2000));
        assertThat(t).containsEntry("days", 3).containsEntry("extraDays", 2).containsEntry("extraPaise", 400_000L)
                .containsEntry("setupDate", "2027-02-10").containsEntry("removalDate", "2027-02-12");

        Map<String, Object> none = StorefrontBookingService.tentDetails(List.of("WEDDING"), Map.of("siteType", "LAWN"),
                d, d, EventDetails.tentDays(d, d, 2, 2000));
        assertThat(none).doesNotContainKey("extraDays");
    }
}
