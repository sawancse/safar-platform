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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Google Places API (New) text search, used by admins to find prospective vendors
 * ("banquet halls in Gachibowli Hyderabad"). Results are shown live and are not stored:
 * Google's terms don't allow caching Places content. A business's phone number is saved
 * only when the admin actually invites it (that is our own outreach record).
 *
 * Needs GOOGLE_PLACES_API_KEY (a key with "Places API (New)" enabled and billing on).
 */
@Slf4j
@Component
public class GooglePlacesClient {

    private static final String URL = "https://places.googleapis.com/v1/places:searchText";
    // Phone numbers are in the Enterprise field set; keep the mask to what the admin sees.
    private static final String FIELD_MASK = String.join(",",
            "places.id", "places.displayName", "places.formattedAddress", "places.nationalPhoneNumber",
            "places.internationalPhoneNumber", "places.rating", "places.userRatingCount",
            "places.googleMapsUri", "places.websiteUri", "places.businessStatus", "nextPageToken");

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ObjectMapper mapper;
    private final String apiKey;

    public GooglePlacesClient(ObjectMapper mapper, @Value("${google.places.api-key:}") String apiKey) {
        this.mapper = mapper;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
    }

    public boolean configured() { return !apiKey.isEmpty(); }

    public record Place(String placeId, String name, String address, String phone, String rawPhone,
                        Double rating, Integer ratingCount, String mapsUrl, String website, String businessStatus) {}

    public record Page(List<Place> places, String nextPageToken) {}

    public static class NotConfiguredException extends RuntimeException {
        public NotConfiguredException() {
            super("Google Places search isn't set up: add GOOGLE_PLACES_API_KEY to services-service and restart it");
        }
    }

    public Page search(String query, String pageToken) {
        if (!configured()) throw new NotConfiguredException();
        if (query == null || query.isBlank()) throw new IllegalArgumentException("Type what to search for, e.g. 'caterers in Kukatpally Hyderabad'");
        if (query.length() > 200) throw new IllegalArgumentException("Search text is too long");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("textQuery", query.trim());
        body.put("regionCode", "IN");
        body.put("languageCode", "en");
        body.put("pageSize", 20);
        if (pageToken != null && !pageToken.isBlank()) body.put("pageToken", pageToken);

        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(URL))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .header("X-Goog-Api-Key", apiKey)
                    .header("X-Goog-FieldMask", FIELD_MASK)
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            JsonNode root = mapper.readTree(res.body() == null || res.body().isBlank() ? "{}" : res.body());
            if (res.statusCode() != 200) {
                String msg = root.path("error").path("message").asText("HTTP " + res.statusCode());
                log.warn("Google Places search failed: {} {}", res.statusCode(), msg);
                throw new IllegalStateException("Google Places search failed: " + msg);
            }
            return parse(root);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Couldn't reach Google Places: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Google Places search was interrupted", e);
        }
    }

    static Page parse(JsonNode root) {
        List<Place> out = new ArrayList<>();
        for (JsonNode p : root.path("places")) {
            String intl = text(p, "internationalPhoneNumber");
            String national = text(p, "nationalPhoneNumber");
            String raw = intl != null ? intl : national;
            out.add(new Place(
                    text(p, "id"),
                    p.path("displayName").path("text").asText(null),
                    text(p, "formattedAddress"),
                    LeadImportParser.normalizeMobile(raw),   // null for landlines: can't WhatsApp them
                    raw,
                    p.hasNonNull("rating") ? p.get("rating").asDouble() : null,
                    p.hasNonNull("userRatingCount") ? p.get("userRatingCount").asInt() : null,
                    text(p, "googleMapsUri"),
                    text(p, "websiteUri"),
                    text(p, "businessStatus")));
        }
        return new Page(out, text(root, "nextPageToken"));
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() || v.asText().isBlank() ? null : v.asText();
    }
}
