package com.safar.hotels.supplier.liteapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.safar.hotels.config.HotelsProperties;
import com.safar.hotels.supplier.HotelSupplier;
import com.safar.hotels.supplier.HotelSupplierException;
import com.safar.hotels.supplier.HotelSupplyAdapter;
import com.safar.hotels.supplier.model.SupplierModels.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * LiteAPI (Nuitée) v3.0. Search/data on {@code api.liteapi.travel}, prebook/book/cancel on
 * {@code book.liteapi.travel}. Auth header {@code X-API-Key}.
 *
 * Search asks for LiteAPI's price with {@code hotels.liteapi.margin} (default 3%; 0 is refused at
 * prebook), then our MarkupService adds our own margin on top. We are merchant
 * of record, so booking pays LiteAPI with {@code hotels.liteapi.payment-method}
 * (default ACC_CREDIT_CARD = the company card saved in the LiteAPI dashboard).
 */
@Component
@Slf4j
public class LiteApiHotelAdapter implements HotelSupplyAdapter {

    private static final Duration SUMMARY_TTL = Duration.ofHours(24);
    private static final int DATA_BATCH = 100;
    /** Most hotels a name search prices at once; a name like "taj" across India can match many. */
    private static final int NAME_MATCH_LIMIT = 50;

    private final WebClient http;
    private final ObjectMapper mapper;
    private final HotelsProperties props;

    /** hotelId → (summary, fetchedAt). Names/photos rarely change; saves a call per search. */
    private final Map<String, CachedSummary> summaryCache = new ConcurrentHashMap<>();

    /** Search text → what it names. Areas and cities don't move; saves two calls per search. */
    private final Map<String, CachedPlace> placeCache = new ConcurrentHashMap<>();
    private static final Duration PLACE_TTL = Duration.ofDays(7);
    private static final int PLACE_CACHE_MAX = 5000;

    /** hotelId → PIN code digits and city. For whole-state searches. */
    private final Map<String, HotelPin> pinCache = new ConcurrentHashMap<>();
    private static final int PIN_CACHE_MAX = 50000;

    public LiteApiHotelAdapter(@Qualifier("supplierWebClient") WebClient http,
                               ObjectMapper mapper,
                               HotelsProperties props) {
        this.http = http;
        this.mapper = mapper;
        this.props = props;
    }

    private HotelsProperties.LiteApi cfg() {
        return props.getLiteapi();
    }

    @Override
    public HotelSupplier supplier() {
        return HotelSupplier.LITEAPI;
    }

    @Override
    public boolean isActive() {
        return inactiveReason() == null;
    }

    @Override
    public String inactiveReason() {
        if (!cfg().isEnabled()) return "LITEAPI_ENABLED=false";
        if (cfg().getApiKey() == null || cfg().getApiKey().isBlank()) return "LITEAPI_API_KEY not set";
        return null;
    }

    /** True when the configured key is a sandbox key (prefix "sand_"). Shown in admin. */
    public boolean isSandboxKey() {
        String k = cfg().getApiKey();
        return k != null && k.startsWith("sand_");
    }

    // ── search ──────────────────────────────────────────────────────────────

    @Override
    public List<SupplierHotelRates> search(HotelSearchQuery q) {
        ObjectNode body = mapper.createObjectNode();
        ArrayNode occ = body.putArray("occupancies");
        for (Occupancy o : q.occupancies()) {
            ObjectNode n = occ.addObject();
            n.put("adults", o.adults());
            ArrayNode kids = n.putArray("children");
            o.childrenAges().forEach(kids::add);
        }
        body.put("currency", q.currency());
        body.put("guestNationality", q.guestNationality());
        body.put("checkin", q.checkin().toString());
        body.put("checkout", q.checkout().toString());
        if (q.hotelIds() != null && !q.hotelIds().isEmpty()) {
            ArrayNode ids = body.putArray("hotelIds");
            q.hotelIds().forEach(ids::add);
        } else if (q.hotelName() != null && !q.hotelName().isBlank()) {
            List<String> found = hotelIdsByName(q.hotelName(), q.city(), q.countryCode());
            if (found.isEmpty()) return List.of();
            ArrayNode ids = body.putArray("hotelIds");
            found.forEach(ids::add);
        } else if (q.placeId() != null && !q.placeId().isBlank()) {
            body.put("placeId", q.placeId());
        } else if (q.latitude() != null && q.longitude() != null) {
            body.put("latitude", q.latitude());
            body.put("longitude", q.longitude());
            body.put("radius", q.radiusMeters() == null ? 10000 : q.radiusMeters());
        } else if (q.city() != null && !q.city().isBlank()) {
            body.put("cityName", q.city());
            body.put("countryCode", q.countryCode() == null ? "IN" : q.countryCode());
        } else {
            throw new IllegalArgumentException("Search needs a city, a hotel name, coordinates or hotel ids");
        }
        if (q.stars() != null && !q.stars().isEmpty()) {
            ArrayNode s = body.putArray("starRating");
            q.stars().forEach(s::add);
        }
        body.put("margin", cfg().getMargin());       // must be > 0 or prebook fails; our markup comes on top
        body.put("maxRatesPerHotel", cfg().getMaxRatesPerHotel());
        boolean pinFilter = q.pinPrefixes() != null && !q.pinPrefixes().isEmpty();
        // A state's bounding box spills into its neighbours; ask for more so the filter leaves enough.
        body.put("limit", Math.max(1, pinFilter ? q.limit() * 2 : q.limit()));
        body.put("includeHotelData", true);
        body.put("timeout", Math.min(cfg().getTimeoutSeconds(), 30));

        JsonNode root = call(HttpMethod.POST, cfg().getBaseUrl() + "/hotels/rates", body);
        List<SupplierHotelRates> rates = LiteApiMapper.parseRates(root);
        if (pinFilter) rates = keepPinPrefixes(rates, q.pinPrefixes());
        return fillSummaries(rates);
    }

    /**
     * Drop hotels whose PIN code starts with none of {@code prefixes}. A hotel with no PIN on file
     * is dropped only when its city is one we just saw outside the prefixes (e.g. Mysore in a Kerala
     * search); otherwise it is kept. If the lookup fails, nothing is dropped.
     */
    private List<SupplierHotelRates> keepPinPrefixes(List<SupplierHotelRates> rates, List<String> prefixes) {
        List<String> missing = rates.stream().map(SupplierHotelRates::supplierHotelId)
                .filter(id -> !pinCache.containsKey(id)).toList();
        try {
            for (int i = 0; i < missing.size(); i += DATA_BATCH) {
                List<String> batch = missing.subList(i, Math.min(missing.size(), i + DATA_BATCH));
                JsonNode root = call(HttpMethod.GET, cfg().getBaseUrl() + "/data/hotels?limit=" + batch.size()
                        + "&hotelIds=" + String.join(",", batch), null);
                if (pinCache.size() > PIN_CACHE_MAX) pinCache.clear();
                batch.forEach(id -> pinCache.put(id, new HotelPin("", "")));
                for (JsonNode h : root.path("data")) {
                    String id = h.path("id").asText(null);
                    if (id != null) {
                        pinCache.put(id, new HotelPin(h.path("zip").asText("").replaceAll("\\D", ""),
                                h.path("city").asText("").trim().toLowerCase(Locale.ROOT)));
                    }
                }
            }
        } catch (HotelSupplierException e) {
            log.warn("LiteAPI PIN lookup failed, showing the whole area unfiltered: {}", e.getMessage());
            return rates;
        }
        return filterByPin(rates, prefixes, id -> pinCache.getOrDefault(id, new HotelPin("", "")));
    }

    /** Pure filter, see {@link #keepPinPrefixes}. */
    static List<SupplierHotelRates> filterByPin(List<SupplierHotelRates> rates, List<String> prefixes,
                                                java.util.function.Function<String, HotelPin> pinOf) {
        Set<String> outsideCities = new HashSet<>();
        Set<String> insideCities = new HashSet<>();
        for (SupplierHotelRates r : rates) {
            HotelPin p = pinOf.apply(r.supplierHotelId());
            if (p.pin().isEmpty() || p.city().isEmpty()) continue;
            (prefixes.stream().anyMatch(p.pin()::startsWith) ? insideCities : outsideCities).add(p.city());
        }
        outsideCities.removeAll(insideCities);       // a city seen on both sides is a border town: keep
        return rates.stream()
                .filter(r -> {
                    HotelPin p = pinOf.apply(r.supplierHotelId());
                    if (!p.pin().isEmpty()) return prefixes.stream().anyMatch(p.pin()::startsWith);
                    return !outsideCities.contains(p.city());
                })
                .toList();
    }

    /** A hotel's PIN code digits and lower-case city; "" when not on file. */
    record HotelPin(String pin, String city) {}

    // ── place lookup (area / landmark / city / hotel) ──────────────────────

    @Override
    public Optional<PlaceMatch> resolvePlace(String text, String countryCode) {
        if (text == null || text.isBlank()) return Optional.empty();
        String cc = countryCode == null ? "IN" : countryCode;
        String key = cc + "|" + text.trim().toLowerCase(Locale.ROOT);
        CachedPlace hit = placeCache.get(key);
        Instant now = Instant.now();
        if (hit != null && hit.fetchedAt.plus(PLACE_TTL).isAfter(now)) return hit.match;

        Optional<PlaceMatch> match = Optional.empty();
        JsonNode list = call(HttpMethod.GET,
                cfg().getBaseUrl() + "/data/places?textQuery=" + urlSafe(text.trim()), null);
        JsonNode first = list.path("data").path(0);
        String placeId = first.path("placeId").asText(null);
        if (placeId != null) {
            PlaceKind kind = LiteApiMapper.classifyPlace(first.path("types"));
            if (kind != PlaceKind.OTHER) {
                JsonNode detail = call(HttpMethod.GET, cfg().getBaseUrl() + "/data/places/" + urlSafe(placeId), null);
                match = LiteApiMapper.parsePlaceDetail(detail, kind, cc, placeId);
            }
        }
        if (placeCache.size() > PLACE_CACHE_MAX) placeCache.clear();
        placeCache.put(key, new CachedPlace(match, now));
        return match;
    }

    /**
     * Hotel ids whose name contains {@code name} (LiteAPI matches partially, case-insensitive),
     * optionally only in {@code city}. Also warms the summary cache with what it returns.
     */
    private List<String> hotelIdsByName(String name, String city, String countryCode) {
        StringBuilder url = new StringBuilder(cfg().getBaseUrl())
                .append("/data/hotels?countryCode=").append(urlSafe(countryCode == null ? "IN" : countryCode))
                .append("&hotelName=").append(urlSafe(name.trim()))
                .append("&limit=").append(NAME_MATCH_LIMIT);
        if (city != null && !city.isBlank()) url.append("&cityName=").append(urlSafe(city.trim()));
        JsonNode root = call(HttpMethod.GET, url.toString(), null);
        Map<String, HotelSummary> found = LiteApiMapper.parseHotelSummaries(root.path("data"));
        Instant now = Instant.now();
        found.forEach((id, s) -> summaryCache.put(id, new CachedSummary(s, now)));
        List<String> ids = new ArrayList<>();
        for (JsonNode h : root.path("data")) {          // keep LiteAPI's relevance order
            String id = h.path("id").asText(null);
            if (id != null && !ids.contains(id)) ids.add(id);
        }
        return ids;
    }

    /** Add name/photo/stars to results whose inline hotel data was missing. */
    private List<SupplierHotelRates> fillSummaries(List<SupplierHotelRates> rates) {
        Instant now = Instant.now();
        rates.stream().filter(r -> r.hotel() != null)
                .forEach(r -> summaryCache.put(r.supplierHotelId(), new CachedSummary(r.hotel(), now)));

        List<String> missing = rates.stream()
                .filter(r -> r.hotel() == null)
                .map(SupplierHotelRates::supplierHotelId)
                .filter(id -> {
                    CachedSummary c = summaryCache.get(id);
                    return c == null || c.fetchedAt.plus(SUMMARY_TTL).isBefore(now);
                })
                .toList();
        for (int i = 0; i < missing.size(); i += DATA_BATCH) {
            List<String> batch = missing.subList(i, Math.min(missing.size(), i + DATA_BATCH));
            try {
                JsonNode root = call(HttpMethod.GET,
                        cfg().getBaseUrl() + "/data/hotels?limit=" + batch.size()
                                + "&hotelIds=" + String.join(",", batch), null);
                LiteApiMapper.parseHotelSummaries(root.path("data"))
                        .forEach((id, s) -> summaryCache.put(id, new CachedSummary(s, now)));
            } catch (HotelSupplierException e) {
                log.warn("LiteAPI /data/hotels lookup failed, showing hotels without content: {}", e.getMessage());
            }
        }
        return rates.stream()
                .map(r -> {
                    if (r.hotel() != null) return r;
                    CachedSummary c = summaryCache.get(r.supplierHotelId());
                    return c == null ? r : new SupplierHotelRates(r.supplierHotelId(), c.summary, r.offers());
                })
                .toList();
    }

    // ── content ─────────────────────────────────────────────────────────────

    @Override
    public SupplierHotelContent content(String supplierHotelId) {
        JsonNode root = call(HttpMethod.GET,
                cfg().getBaseUrl() + "/data/hotel?hotelId=" + urlSafe(supplierHotelId), null);
        return LiteApiMapper.parseContent(root);
    }

    // ── prebook / book / cancel ────────────────────────────────────────────

    @Override
    public PrebookResult prebook(String supplierOfferId) {
        ObjectNode body = mapper.createObjectNode();
        body.put("offerId", supplierOfferId);
        body.put("usePaymentSdk", cfg().isUsePaymentSdk());   // LITEAPI_USE_PAYMENT_SDK
        JsonNode root = call(HttpMethod.POST, cfg().getBookUrl() + "/rates/prebook", body);
        JsonNode d = root.path("data");
        log.info("LiteAPI prebook {} usePaymentSdk={} transactionId={} secretKey={}",
                d.path("prebookId").asText(null), cfg().isUsePaymentSdk(),
                d.path("transactionId").asText(null), d.hasNonNull("secretKey") ? "present" : "none");
        return LiteApiMapper.parsePrebook(root);
    }

    @Override
    public SupplierBookingResult book(SupplierBookRequest r) {
        ObjectNode body = mapper.createObjectNode();
        body.put("prebookId", r.prebookId());
        body.put("clientReference", r.clientReference());
        ObjectNode holder = body.putObject("holder");
        holder.put("firstName", r.holder().firstName());
        holder.put("lastName", r.holder().lastName());
        holder.put("email", r.holder().email());
        holder.put("phone", r.holder().phone());
        ArrayNode guests = body.putArray("guests");
        for (RoomGuest g : r.guests()) {
            ObjectNode n = guests.addObject();
            n.put("occupancyNumber", g.occupancyNumber());
            n.put("firstName", g.firstName());
            n.put("lastName", g.lastName());
            n.put("email", g.email());
        }
        body.putObject("payment").put("method", cfg().getPaymentMethod());

        try {
            JsonNode root = call(HttpMethod.POST, cfg().getBookUrl() + "/rates/book", body);
            return requireConfirmed(LiteApiMapper.parseBooking(root));
        } catch (HotelSupplierException e) {
            if ("4005".equals(e.getSupplierCode())) {
                // Duplicate clientReference: an earlier attempt already booked. Fetch it instead.
                log.warn("LiteAPI says booking {} already exists; fetching it", r.clientReference());
                return requireConfirmed(findBooking(r.clientReference())
                        .orElseThrow(() -> new HotelSupplierException("LiteAPI reported a duplicate booking but none was found",
                                "4005", 200, null, false)));
            }
            throw e;
        }
    }

    private SupplierBookingResult requireConfirmed(SupplierBookingResult b) {
        if (!"CONFIRMED".equalsIgnoreCase(b.status())) {
            String s = b.status() == null ? "" : b.status().toUpperCase(java.util.Locale.ROOT);
            boolean definite = s.startsWith("FAIL") || s.startsWith("CANCEL") || s.startsWith("REJECT");
            throw new HotelSupplierException("LiteAPI booking " + b.supplierBookingId()
                    + " is " + b.status() + ", not CONFIRMED", null, 200, null, definite);
        }
        return b;
    }

    @Override
    public Optional<SupplierBookingResult> findBooking(String clientReference) {
        try {
            JsonNode root = call(HttpMethod.GET,
                    cfg().getBookUrl() + "/bookings?clientReference=" + urlSafe(clientReference), null);
            JsonNode d = root.path("data");
            if (d.isMissingNode() || d.isNull() || (d.isArray() && d.isEmpty())) return Optional.empty();
            return Optional.of(LiteApiMapper.parseBooking(root));
        } catch (HotelSupplierException e) {
            log.warn("LiteAPI booking lookup by clientReference {} failed: {}", clientReference, e.getMessage());
            throw e;
        }
    }

    @Override
    public Optional<SupplierBookingResult> getBooking(String supplierBookingId) {
        JsonNode root = call(HttpMethod.GET, cfg().getBookUrl() + "/bookings/" + urlSafe(supplierBookingId), null);
        JsonNode d = root.path("data");
        if (d.isMissingNode() || d.isNull()) return Optional.empty();
        return Optional.of(LiteApiMapper.parseBooking(root));
    }

    @Override
    public SupplierCancelResult cancel(String supplierBookingId) {
        JsonNode root = call(HttpMethod.PUT,
                cfg().getBookUrl() + "/bookings/" + urlSafe(supplierBookingId) + "?timeout=20", null);
        return LiteApiMapper.parseCancel(root);
    }

    // ── HTTP ────────────────────────────────────────────────────────────────

    private JsonNode call(HttpMethod method, String url, JsonNode body) {
        if (!isActive()) throw new HotelSupplierException("LiteAPI is switched off: " + inactiveReason());
        try {
            WebClient.RequestBodySpec spec = http.method(method)
                    .uri(url)
                    .header("X-API-Key", cfg().getApiKey())
                    .contentType(MediaType.APPLICATION_JSON);
            String raw = (body == null ? spec : spec.bodyValue(mapper.writeValueAsString(body)))
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(Duration.ofSeconds(cfg().getTimeoutSeconds() + 10L))
                    .block();
            JsonNode root = mapper.readTree(raw == null || raw.isBlank() ? "{}" : raw);
            String code = LiteApiMapper.errorCode(root);
            if (code != null) {
                // The supplier answered and refused: a definite "no".
                throw new HotelSupplierException("LiteAPI error " + code + ": "
                        + LiteApiMapper.errorMessage(root), code, 200, null, true);
            }
            return root;
        } catch (WebClientResponseException e) {
            JsonNode err = null;
            try { err = mapper.readTree(e.getResponseBodyAsString()); } catch (Exception ignored) { }
            String code = LiteApiMapper.errorCode(err);
            String msg = LiteApiMapper.errorMessage(err);
            throw new HotelSupplierException("LiteAPI " + e.getStatusCode().value() + " on "
                    + method + " " + path(url) + (code == null ? "" : " (code " + code + ")")
                    + (msg == null ? "" : ": " + msg), code, e.getStatusCode().value(), e,
                    HotelSupplierException.isDefiniteHttp(e.getStatusCode().value()));
        } catch (HotelSupplierException e) {
            throw e;
        } catch (Exception e) {
            throw new HotelSupplierException("LiteAPI call failed on " + method + " " + path(url)
                    + ": " + e.getMessage(), null, null, e, false);   // no reply: outcome unknown
        }
    }

    /** URL without query string, for log/error messages. */
    private static String path(String url) {
        int q = url.indexOf('?');
        return q < 0 ? url : url.substring(0, q);
    }

    private static String urlSafe(String s) {
        return java.net.URLEncoder.encode(s, java.nio.charset.StandardCharsets.UTF_8);
    }

    private record CachedSummary(HotelSummary summary, Instant fetchedAt) {}

    private record CachedPlace(Optional<PlaceMatch> match, Instant fetchedAt) {}
}
