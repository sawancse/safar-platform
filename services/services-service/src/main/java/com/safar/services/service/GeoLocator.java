package com.safar.services.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Turns a pincode or city into coordinates, and a phone's GPS position into area / city /
 * pincode, for the services location search. Uses Google Places API (New) — the Geocoding
 * API is not enabled on our key.
 *
 * Results live only in memory for a day (no Places content is stored in the database), and
 * calls are capped per minute because the public search can trigger them.
 */
@Slf4j
@Component
public class GeoLocator {

    public record Point(double lat, double lng) {}

    /** A resolved place: label for the UI ("Koramangala, Bengaluru"), city, pincode, point. */
    public record Place(String label, String area, String city, String state, String pincode, Point point) {}

    private static final String TEXT_URL = "https://places.googleapis.com/v1/places:searchText";
    private static final String NEARBY_URL = "https://places.googleapis.com/v1/places:searchNearby";
    private static final String MASK = "places.location,places.addressComponents";
    private static final long TTL_MS = Duration.ofHours(24).toMillis();
    private static final int MAX_CALLS_PER_MINUTE = 60;
    private static final int MAX_CACHE = 5000;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper mapper;
    private final String apiKey;

    private record Cached(Optional<Place> place, long at) {}
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private final Deque<Long> calls = new ArrayDeque<>();

    public GeoLocator(ObjectMapper mapper, @Value("${google.places.api-key:}") String apiKey) {
        this.mapper = mapper;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
    }

    public boolean configured() { return !apiKey.isEmpty(); }

    /** Pincode or city (or "area, city") → place with coordinates. Empty when unknown/unavailable. */
    public Optional<Place> forward(String text) {
        if (text == null || text.isBlank() || text.length() > 120) return Optional.empty();
        String key = "f:" + text.trim().toLowerCase(Locale.ROOT);
        return cached(key, () -> {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("textQuery", text.trim() + ", India");
            body.put("regionCode", "IN");
            body.put("languageCode", "en");
            body.put("pageSize", 1);
            return call(TEXT_URL, body);
        });
    }

    /** GPS position → nearest address (area, city, pincode). Rounded to ~100 m so nearby taps share a cache entry. */
    public Optional<Place> reverse(double lat, double lng) {
        if (!validPoint(lat, lng)) return Optional.empty();
        double rl = Math.round(lat * 1000) / 1000.0, rg = Math.round(lng * 1000) / 1000.0;
        String key = "r:" + rl + "," + rg;
        Optional<Place> p = cached(key, () -> {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("maxResultCount", 1);
            body.put("rankPreference", "DISTANCE");
            body.put("languageCode", "en");
            body.put("locationRestriction", Map.of("circle", Map.of(
                    "center", Map.of("latitude", rl, "longitude", rg), "radius", 1000.0)));
            return call(NEARBY_URL, body);
        });
        // Keep the customer's own point, not the nearby business's.
        return p.map(x -> new Place(x.label(), x.area(), x.city(), x.state(), x.pincode(), new Point(lat, lng)));
    }

    public static boolean validPoint(double lat, double lng) {
        // India's bounding box, roughly; rejects 0,0 and swapped coordinates.
        return lat >= 6 && lat <= 37.5 && lng >= 68 && lng <= 98;
    }

    /** Great-circle distance in km. */
    public static double km(Point a, Point b) {
        double r = 6371.0;
        double dLat = Math.toRadians(b.lat() - a.lat()), dLng = Math.toRadians(b.lng() - a.lng());
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(a.lat())) * Math.cos(Math.toRadians(b.lat()))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * r * Math.asin(Math.sqrt(h));
    }

    // ── internals ──────────────────────────────────────────

    private interface Fetch { Optional<Place> get() throws Exception; }

    private Optional<Place> cached(String key, Fetch fetch) {
        long now = System.currentTimeMillis();
        Cached c = cache.get(key);
        if (c != null && now - c.at() < TTL_MS) return c.place();
        if (!configured() || !takeCallSlot(now)) return Optional.empty();
        Optional<Place> p;
        try {
            p = fetch.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            log.warn("Places lookup failed for {}: {}", key, e.getMessage());
            return Optional.empty();   // not cached: try again next time
        }
        if (cache.size() >= MAX_CACHE) cache.clear();
        cache.put(key, new Cached(p, now));
        return p;
    }

    private synchronized boolean takeCallSlot(long now) {
        while (!calls.isEmpty() && now - calls.peekFirst() > 60_000) calls.pollFirst();
        if (calls.size() >= MAX_CALLS_PER_MINUTE) return false;
        calls.addLast(now);
        return true;
    }

    private Optional<Place> call(String url, Map<String, Object> body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json")
                .header("X-Goog-Api-Key", apiKey)
                .header("X-Goog-FieldMask", MASK)
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) throw new IllegalStateException("HTTP " + res.statusCode());
        JsonNode first = mapper.readTree(res.body()).path("places").path(0);
        return first.isMissingNode() ? Optional.empty() : Optional.ofNullable(parse(first));
    }

    static Place parse(JsonNode p) {
        JsonNode loc = p.path("location");
        if (!loc.has("latitude")) return null;
        String area = null, city = null, district = null, state = null, pin = null;
        for (JsonNode c : p.path("addressComponents")) {
            String name = c.path("longText").asText(null);
            for (JsonNode t : c.path("types")) {
                switch (t.asText()) {
                    case "sublocality_level_1" -> { if (area == null) area = name; }
                    case "locality" -> city = name;
                    case "administrative_area_level_3" -> { if (district == null) district = name; }
                    case "administrative_area_level_1" -> state = name;
                    case "postal_code" -> pin = name;
                    default -> { }
                }
            }
        }
        if (city == null && district != null) city = district.replaceFirst("(?i)\\s+(urban|rural|district)$", "");
        String label = area != null && city != null && !area.equalsIgnoreCase(city) ? area + ", " + city
                : city != null ? city : state;
        return new Place(label, area, city, state, pin,
                new Point(loc.path("latitude").asDouble(), loc.path("longitude").asDouble()));
    }
}
