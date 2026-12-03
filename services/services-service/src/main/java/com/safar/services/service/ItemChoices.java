package com.safar.services.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.ServiceItem;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Per-item choices a customer makes when booking a storefront item, e.g. for a
 * singer: genre, with / without sound equipment, arrival time, song requests.
 *
 * The vendor configures them in the item's options JSON:
 * <pre>
 *   options.booking = {
 *     "genres": ["Bollywood", "Sufi"],             // empty / missing → STANDARD_GENRES
 *     "sound": { "mode": "CHOICE", "withPricePaise": 300000 },  // CHOICE | INCLUDED | NONE
 *     "arrivalTime": true,
 *     "songRequests": true
 *   }
 * </pre>
 * Every SINGER item gets choices even if the vendor hasn't set them up
 * (standard genres, sound preference at no extra cost, arrival time, song requests).
 *
 * The price of "with sound" always comes from the vendor's item — the client
 * only sends WITH / WITHOUT.
 */
public final class ItemChoices {

    public static final List<String> STANDARD_GENRES = List.of(
            "Bollywood", "Sufi", "Ghazal", "Classical", "Semi-classical", "Devotional / Bhajan",
            "Folk", "Punjabi", "Retro / Old Hindi", "Western / English", "Rock", "Pop",
            "Jazz", "Carnatic", "Regional");

    public static final int MAX_SONG_REQUESTS_CHARS = 1000;
    public static final long MAX_SOUND_PRICE_PAISE = 10_000_000L; // ₹1,00,000

    public enum SoundMode { CHOICE, INCLUDED, NONE }

    public record Config(boolean enabled, List<String> genres, SoundMode soundMode, long soundWithPricePaise,
                         boolean arrivalTime, boolean songRequests) {
        static final Config OFF = new Config(false, List.of(), SoundMode.NONE, 0, false, false);
    }

    /** Validated choices to store on the booking, plus the extra charge per unit of qty. */
    public record Resolved(Map<String, Object> choices, long addonPaise) {
        static final Resolved NONE = new Resolved(Map.of(), 0);
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern HH_MM = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");

    private ItemChoices() {}

    public static Config config(ServiceItem item, String listingServiceType) {
        JsonNode b = null;
        if (item.getOptionsJson() != null && !item.getOptionsJson().isBlank()) {
            try {
                b = JSON.readTree(item.getOptionsJson()).path("booking");
            } catch (Exception ignored) {
                b = null;
            }
        }
        boolean singer = "SINGER".equalsIgnoreCase(listingServiceType);
        boolean configured = b != null && b.isObject();
        if (!singer && !configured) return Config.OFF;

        List<String> genres = new ArrayList<>();
        if (configured && b.path("genres").isArray()) {
            for (JsonNode g : b.path("genres")) {
                String s = g.asText("").trim();
                if (!s.isEmpty() && s.length() <= 40 && genres.stream().noneMatch(x -> x.equalsIgnoreCase(s))) genres.add(s);
            }
        }
        if (genres.isEmpty() && singer) genres = STANDARD_GENRES;

        SoundMode mode = singer ? SoundMode.CHOICE : SoundMode.NONE;
        long withPrice = 0;
        if (configured && b.path("sound").isObject()) {
            try {
                mode = SoundMode.valueOf(b.path("sound").path("mode").asText(mode.name()).toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) { /* keep default */ }
            withPrice = Math.max(0, Math.min(MAX_SOUND_PRICE_PAISE, b.path("sound").path("withPricePaise").asLong(0)));
        }
        if (mode != SoundMode.CHOICE) withPrice = 0;

        boolean arrival = configured ? b.path("arrivalTime").asBoolean(singer) : singer;
        boolean songs = configured ? b.path("songRequests").asBoolean(singer) : singer;
        return new Config(true, List.copyOf(genres), mode, withPrice, arrival, songs);
    }

    /**
     * Check the customer's raw choices against the item's config.
     * @throws IllegalArgumentException with a customer-readable message
     */
    public static Resolved resolve(ServiceItem item, String listingServiceType, Map<String, String> raw) {
        Config c = config(item, listingServiceType);
        if (!c.enabled()) return Resolved.NONE;
        Map<String, String> in = raw == null ? Map.of() : raw;
        String title = "\"" + item.getTitle() + "\"";
        Map<String, Object> out = new LinkedHashMap<>();
        long addon = 0;

        if (!c.genres().isEmpty()) {
            String g = trim(in.get("genre"));
            if (g == null) throw new IllegalArgumentException("Select a genre for " + title);
            String match = c.genres().stream().filter(x -> x.equalsIgnoreCase(g)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Pick one of the listed genres for " + title));
            out.put("genre", match);
        }

        switch (c.soundMode()) {
            case CHOICE -> {
                String s = trim(in.get("sound"));
                if (s == null) throw new IllegalArgumentException("Choose with or without sound equipment for " + title);
                s = s.toUpperCase(Locale.ROOT);
                if (!s.equals("WITH") && !s.equals("WITHOUT")) {
                    throw new IllegalArgumentException("Sound equipment must be WITH or WITHOUT for " + title);
                }
                out.put("sound", s);
                if (s.equals("WITH")) {
                    addon = c.soundWithPricePaise();
                    out.put("soundPricePaise", addon);
                }
            }
            case INCLUDED -> out.put("sound", "INCLUDED");
            case NONE -> { /* vendor doesn't provide sound — nothing to choose */ }
        }

        if (c.arrivalTime()) {
            String t = trim(in.get("arrivalTime"));
            if (t == null) throw new IllegalArgumentException("Enter the arrival time for " + title);
            if (!HH_MM.matcher(t).matches()) throw new IllegalArgumentException("Arrival time must be HH:mm for " + title);
            out.put("arrivalTime", t);
        }

        if (c.songRequests()) {
            String songs = trim(in.get("songRequests"));
            if (songs != null) {
                if (songs.length() > MAX_SONG_REQUESTS_CHARS) {
                    throw new IllegalArgumentException("Song requests for " + title + " must be under "
                            + MAX_SONG_REQUESTS_CHARS + " characters");
                }
                out.put("songRequests", songs);
            }
        }
        return new Resolved(java.util.Collections.unmodifiableMap(out), addon); // keeps display order
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
