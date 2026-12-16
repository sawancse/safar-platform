package com.safar.services.service;

import com.safar.services.entity.ServiceItem;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ItemChoicesTest {

    private static ServiceItem item(String optionsJson) {
        ServiceItem i = new ServiceItem();
        i.setId(UUID.randomUUID());
        i.setTitle("Live band");
        i.setBasePricePaise(2_000_000L); // ₹20,000
        i.setStatus("ACTIVE");
        i.setOptionsJson(optionsJson);
        return i;
    }

    private static Map<String, String> choices(String genre, String sound, String arrival, String songs) {
        Map<String, String> m = new HashMap<>();
        if (genre != null) m.put("genre", genre);
        if (sound != null) m.put("sound", sound);
        if (arrival != null) m.put("arrivalTime", arrival);
        if (songs != null) m.put("songRequests", songs);
        return m;
    }

    private static final String CONFIGURED = """
            {"booking":{"genres":["Bollywood","Sufi"],
                        "sound":{"mode":"CHOICE","withPricePaise":300000},
                        "arrivalTime":true,"songRequests":true}}""";

    @Test
    void singerWithoutSetup_getsDefaults_freeSoundChoice() {
        ItemChoices.Config c = ItemChoices.config(item(null), "SINGER");
        assertThat(c.enabled()).isTrue();
        assertThat(c.genres()).isEqualTo(ItemChoices.STANDARD_GENRES);
        assertThat(c.soundMode()).isEqualTo(ItemChoices.SoundMode.CHOICE);
        assertThat(c.soundWithPricePaise()).isZero();
        assertThat(c.arrivalTime()).isTrue();
        assertThat(c.songRequests()).isTrue();
    }

    @Test
    void nonSingerWithoutSetup_hasNoChoices() {
        ServiceItem cake = item("{\"links\":[]}");
        assertThat(ItemChoices.config(cake, "CAKE_DESIGNER").enabled()).isFalse();
        assertThat(ItemChoices.resolve(cake, "CAKE_DESIGNER", null).choices()).isEmpty();
    }

    @Test
    void withSound_addsVendorPrice_genreCanonicalised() {
        ItemChoices.Resolved r = ItemChoices.resolve(item(CONFIGURED), "SINGER",
                choices("sufi", "with", "18:30", "  Kun Faya Kun  "));
        assertThat(r.addonPaise()).isEqualTo(300_000);
        assertThat(r.choices())
                .containsEntry("genre", "Sufi")
                .containsEntry("sound", "WITH")
                .containsEntry("arrivalTime", "18:30")
                .containsEntry("songRequests", "Kun Faya Kun");
    }

    @Test
    void withoutSound_costsNothing_songsOptional() {
        ItemChoices.Resolved r = ItemChoices.resolve(item(CONFIGURED), "SINGER",
                choices("Bollywood", "WITHOUT", "09:00", null));
        assertThat(r.addonPaise()).isZero();
        assertThat(r.choices()).doesNotContainKey("songRequests").containsEntry("sound", "WITHOUT");
    }

    @Test
    void rejectsMissingOrInvalidChoices() {
        ServiceItem it = item(CONFIGURED);
        assertThatThrownBy(() -> ItemChoices.resolve(it, "SINGER", choices(null, "WITH", "18:00", null)))
                .hasMessageContaining("Select a genre");
        assertThatThrownBy(() -> ItemChoices.resolve(it, "SINGER", choices("Rock", "WITH", "18:00", null)))
                .hasMessageContaining("listed genres");
        assertThatThrownBy(() -> ItemChoices.resolve(it, "SINGER", choices("Sufi", null, "18:00", null)))
                .hasMessageContaining("with or without sound");
        assertThatThrownBy(() -> ItemChoices.resolve(it, "SINGER", choices("Sufi", "MAYBE", "18:00", null)))
                .hasMessageContaining("WITH or WITHOUT");
        assertThatThrownBy(() -> ItemChoices.resolve(it, "SINGER", choices("Sufi", "WITH", null, null)))
                .hasMessageContaining("arrival time");
        assertThatThrownBy(() -> ItemChoices.resolve(it, "SINGER", choices("Sufi", "WITH", "25:00", null)))
                .hasMessageContaining("HH:mm");
        assertThatThrownBy(() -> ItemChoices.resolve(it, "SINGER", choices("Sufi", "WITH", "18:00", "x".repeat(1001))))
                .hasMessageContaining("under 1000");
    }

    @Test
    void soundIncludedOrNone_needsNoChoice_andNeverCharges() {
        ServiceItem included = item("{\"booking\":{\"sound\":{\"mode\":\"INCLUDED\",\"withPricePaise\":999}}}");
        ItemChoices.Resolved r = ItemChoices.resolve(included, "SINGER", choices("Pop", null, "10:00", null));
        assertThat(r.addonPaise()).isZero();
        assertThat(r.choices()).containsEntry("sound", "INCLUDED");

        ServiceItem none = item("{\"booking\":{\"sound\":{\"mode\":\"NONE\"},\"arrivalTime\":false,\"songRequests\":false}}");
        ItemChoices.Resolved n = ItemChoices.resolve(none, "SINGER", choices("Pop", "WITH", null, "ignored"));
        assertThat(n.addonPaise()).isZero();
        assertThat(n.choices()).containsOnlyKeys("genre");
    }

    @Test
    void clientCannotSetThePrice() {
        Map<String, String> c = choices("Sufi", "WITH", "18:00", null);
        c.put("soundPricePaise", "1");
        assertThat(ItemChoices.resolve(item(CONFIGURED), "SINGER", c).addonPaise()).isEqualTo(300_000);
    }

    @Test
    void quote_addsSoundOncePerQty_notPerDay() {
        ServiceItem band = item(CONFIGURED);
        Map<UUID, Integer> req = new LinkedHashMap<>();
        req.put(band.getId(), 2);
        StorefrontPricing.Quote q = StorefrontPricing.quote(req, Map.of(band.getId(), band), 1,
                new BigDecimal("10"), "SINGER", Map.of(band.getId(), choices("Sufi", "WITH", "18:00", null)));
        // (₹20,000 + ₹3,000 sound) × 2 = ₹46,000
        assertThat(q.totalPaise()).isEqualTo(4_600_000);
        assertThat(q.lines().get(0).addonPaise()).isEqualTo(300_000);
        assertThat(q.lines().get(0).choices()).containsEntry("sound", "WITH");
        assertThat(q.advancePaise()).isEqualTo(460_000);   // 10% advance
    }

    @Test
    void quote_singerWithoutChoices_isRejected() {
        ServiceItem band = item(null);
        assertThatThrownBy(() -> StorefrontPricing.quote(Map.of(band.getId(), 1), Map.of(band.getId(), band), 1,
                BigDecimal.TEN, "SINGER", Map.of()))
                .hasMessageContaining("Select a genre");
    }
}
