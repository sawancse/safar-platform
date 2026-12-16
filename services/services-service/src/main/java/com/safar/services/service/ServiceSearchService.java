package com.safar.services.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.VenueAttributes;
import com.safar.services.repository.ServiceItemRepository;
import com.safar.services.repository.ServiceListingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Location-first search across every service vertical (/services/search on the web):
 * "what" (type and/or free text) + "where" (city, pincode or the phone's GPS) + filters.
 *
 * A vendor matches a location when:
 *  - ServiceCoverage says SERVED (home city / extra cities / pincode list), or
 *  - the customer is inside the vendor's delivery radius and the vendor has no pincode
 *    list that rules the customer out, or
 *  - the vendor serves the city but only some pincodes (PARTIAL: "check your pincode"), or
 *  - the vendor travels outstation (ON_REQUEST), unless the customer turned that off.
 */
@Service
@RequiredArgsConstructor
public class ServiceSearchService {

    public enum Match { SERVED, PARTIAL, ON_REQUEST }

    /** kind = sub-category inside a type, e.g. VENUE + BANQUET_HALL. */
    public record Query(String serviceType, String kind, String q, String where, String pincode, Double lat, Double lng,
                        LocalDate availableOn, Double minRating, boolean topRatedOnly, boolean includeOnRequest,
                        Integer maxKm, String sort) {}

    public record Card(UUID id, String vendorSlug, String serviceType, String businessName, String tagline,
                       String heroImageUrl, String homeCity, BigDecimal avgRating, Integer ratingCount,
                       Integer completedBookingsCount, String trustTier, Boolean outstationCapable,
                       Integer deliveryRadiusKm, String bookingMode, Long fromPricePaise, String priceUnit,
                       Double distanceKm, Match match, String matchNote, String kind) {}

    public record Location(String label, String city, String pincode, Double lat, Double lng) {}

    /**
     * facets = count per type; kinds = count per sub-category of the chosen type (e.g. BANQUET_HALL: 3).
     * type / kind echo what the search ran with, including what was read from the text
     * ("banquet hall" → VENUE / BANQUET_HALL), so the page can highlight the right chips.
     */
    public record Result(List<Card> results, int total, Map<String, Integer> facets, Map<String, Integer> kinds,
                         String type, String kind, String q, Location location) {}

    /**
     * What people type → (type, kind). Longest phrase wins, so "marriage lawn" beats "lawn".
     * Only venue kinds today: VenueAttributes.venueType.
     */
    static final Map<String, String[]> KIND_PHRASES = new LinkedHashMap<>();
    static {
        kind("VENUE", "BANQUET_HALL", "banquet hall", "banquet", "marriage hall", "function hall", "party hall",
                "shaadi hall", "wedding hall", "community hall", "reception hall", "ac hall");
        kind("VENUE", "LAWN", "lawn", "marriage lawn", "wedding lawn", "marriage garden", "wedding garden", "garden venue", "open lawn");
        kind("VENUE", "RESORT", "resort", "wedding resort");
        kind("VENUE", "HOTEL", "hotel venue", "hotel banquet", "5 star hotel", "five star hotel");
        kind("VENUE", "FARMHOUSE", "farmhouse", "farm house");
        kind("VENUE", "KALYANA_MANDAPAM", "kalyana mandapam", "kalyana mantapa", "mandapam", "mantapa", "choultry", "marriage mandapam");
        kind("VENUE", "HERITAGE", "heritage venue", "heritage", "haveli", "palace venue");
        kind("VENUE", "ROOFTOP", "rooftop", "terrace venue");
        kind("VENUE", "CONVENTION_CENTRE", "convention centre", "convention center", "convention hall", "auditorium");
    }
    /** Words left over after a kind phrase that add nothing ("banquet hall near me for wedding"). */
    private static final Set<String> FILLER = Set.of("in", "near", "me", "at", "for", "the", "a", "an", "best", "top",
            "good", "cheap", "budget", "wedding", "marriage", "shaadi", "venue", "venues", "party", "event", "events",
            "reception", "engagement", "and", "with", "of");

    private static void kind(String type, String kind, String... phrases) {
        for (String p : phrases) KIND_PHRASES.put(p, new String[]{type, kind});
    }

    /** Readable kind ("BANQUET_HALL" → "banquet hall") plus every phrase that means it, for text matching. */
    static String kindWords(String kind) {
        if (kind == null) return "";
        StringBuilder sb = new StringBuilder(kind.toLowerCase(Locale.ROOT).replace('_', ' '));
        KIND_PHRASES.forEach((p, tk) -> { if (tk[1].equals(kind)) sb.append(' ').append(p); });
        return sb.toString();
    }

    /** (type, kind, leftover text) when the text names a sub-category; null otherwise. */
    record Interpreted(String type, String kind, String rest) {}

    static Interpreted interpret(String q, String type) {
        if (q == null || q.isBlank()) return null;
        String t = " " + q.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim() + " ";
        String best = null;
        String bestMatch = null;
        for (String p : KIND_PHRASES.keySet()) {
            String[] tk = KIND_PHRASES.get(p);
            if (type != null && !type.equalsIgnoreCase(tk[0])) continue;
            for (String form : new String[]{p, p + "s", p + "es"}) {       // "banquet halls", "farmhouses"
                if (t.contains(" " + form + " ") && (best == null || form.length() > bestMatch.length())) {
                    best = p;
                    bestMatch = form;
                }
            }
        }
        if (best == null) return null;
        String rest = Arrays.stream(t.replaceFirst(" " + java.util.regex.Pattern.quote(bestMatch) + " ", " ").trim().split(" "))
                .filter(w -> !w.isBlank() && !FILLER.contains(w))
                .collect(Collectors.joining(" "));
        String[] tk = KIND_PHRASES.get(best);
        return new Interpreted(tk[0], tk[1], rest.isBlank() ? null : rest);
    }

    /** The sub-category of a listing (venue type for venues), or null. */
    static String kindOf(ServiceListing l) {
        return l instanceof VenueAttributes v && v.getVenueType() != null && !v.getVenueType().isBlank()
                ? v.getVenueType().trim().toUpperCase(Locale.ROOT) : null;
    }

    static final int DEFAULT_RADIUS_KM = 25;
    /** Outstation ("travels on request") partners farther than this are left out: a cake from 500 km away isn't useful. */
    static final int MAX_TRAVEL_KM = 300;
    private static final int MAX_RESULTS = 200;

    private final ServiceListingRepository repo;
    private final ServiceItemRepository itemRepo;
    private final GeoLocator geo;
    private final ObjectMapper mapper;

    @Transactional(readOnly = true)
    public Result search(Query in) {
        Result r = run(in, true);
        // "Heritage Banquets" is a name, not a sub-category: if reading the text as one found
        // nobody, search the words as typed instead.
        if (r.total() == 0 && r.kind() != null && blankToNull(in.kind()) == null) return run(in, false);
        return r;
    }

    private Result run(Query in, boolean interpretText) {
        // 1. Resolve the customer's location.
        String pin = ServiceCoverage.normalizePincode(in.pincode());
        String where = blankToNull(in.where());
        if (pin == null && where != null) pin = ServiceCoverage.normalizePincode(where);
        String city = null;
        if (where != null && ServiceCoverage.normalizePincode(where) == null) {
            String[] parts = where.split(",");
            // "Koramangala, Bengaluru, Karnataka" → the city is the part after the area.
            city = parts.length >= 2 ? parts[1].trim() : parts[0].trim();
        }
        GeoLocator.Point point = null;
        String label = where;
        if (in.lat() != null && in.lng() != null && GeoLocator.validPoint(in.lat(), in.lng())) {
            point = new GeoLocator.Point(in.lat(), in.lng());
            if (city == null && pin == null) {
                var p = geo.reverse(in.lat(), in.lng());
                if (p.isPresent()) {
                    city = p.get().city();
                    pin = p.get().pincode();
                    label = p.get().label();
                }
            }
            if (label == null) label = "Near you";
        } else if (where != null) {
            point = geo.forward(where).map(GeoLocator.Place::point).orElse(null);
        }
        boolean hasLocation = city != null || pin != null || point != null;

        // 2. Candidates: VERIFIED (and free on the date, if given). Type is filtered after facets.
        List<UUID> ids = in.availableOn() != null
                ? repo.findVerifiedIdsAvailableOn(in.availableOn(), null, null)
                : repo.findVerifiedIds(null, null);
        List<ServiceListing> listings = ids.isEmpty() ? List.of() : repo.findAllById(ids);

        // 3. "banquet hall" / "lawn" / "farmhouse" in the text → a type + sub-category, not a name search.
        String type = blankToNull(in.serviceType());
        String kind = blankToNull(in.kind());
        String text = blankToNull(in.q());
        if (kind == null && interpretText) {
            Interpreted it = interpret(text, type);
            if (it != null) {
                type = it.type();
                kind = it.kind();
                text = it.rest();
            }
        }
        if (kind != null) kind = kind.toUpperCase(Locale.ROOT);

        // 4. Text + quality filters.
        List<String> terms = terms(text);
        Map<UUID, Card> matched = new LinkedHashMap<>();
        for (ServiceListing l : listings) {
            if (!terms.isEmpty() && !matchesText(l, terms)) continue;
            if (in.minRating() != null && (l.getAvgRating() == null
                    || l.getAvgRating().doubleValue() < in.minRating())) continue;
            if (in.topRatedOnly() && (l.getTrustTier() == null || "LISTED".equals(l.getTrustTier()))) continue;

            Double dist = null;
            if (point != null) {
                GeoLocator.Point vp = vendorPoint(l);
                if (vp != null) dist = Math.round(GeoLocator.km(point, vp) * 10) / 10.0;
            }
            if (in.maxKm() != null && in.maxKm() > 0 && dist != null && dist > in.maxKm()) continue;

            Match m = null;
            String note = null;
            if (hasLocation) {
                var cov = (city != null || pin != null)
                        ? ServiceCoverage.check(l, city, pin)
                        : new ServiceCoverage.Result(ServiceCoverage.Status.NEED_LOCATION, "");
                int radius = l.getDeliveryRadiusKm() != null && l.getDeliveryRadiusKm() > 0
                        ? l.getDeliveryRadiusKm() : DEFAULT_RADIUS_KM;
                boolean hasPinList = l.getServicePincodes() != null && !l.getServicePincodes().isEmpty();
                boolean inRadius = dist != null && dist <= radius && !(hasPinList && pin != null);
                switch (cov.status()) {
                    case SERVED -> { m = Match.SERVED; note = dist != null ? null : cov.message(); }
                    case NEED_LOCATION -> {
                        if (inRadius) m = Match.SERVED;
                        else if (city != null) { m = Match.PARTIAL; note = "Serves parts of the city. Check your pincode"; }
                    }
                    case NOT_SERVED, ON_REQUEST -> {
                        if (inRadius) m = Match.SERVED;
                        else if (cov.status() == ServiceCoverage.Status.ON_REQUEST && in.includeOnRequest()
                                && (dist == null || dist <= MAX_TRAVEL_KM)) {
                            m = Match.ON_REQUEST; note = "Travels to you on request";
                        }
                    }
                }
                if (m == null) continue;
            }
            matched.put(l.getId(), card(l, dist, m, note, null, null));
        }

        // 5. Facets per type (before the type filter), then the type filter; kinds per
        //    sub-category of that type (before the kind filter), then the kind filter.
        Map<String, Integer> facets = new TreeMap<>();
        matched.values().forEach(c -> facets.merge(c.serviceType(), 1, Integer::sum));
        final String fType = type;
        final String fKind = kind;
        List<Card> ofType = matched.values().stream()
                .filter(c -> fType == null || fType.equalsIgnoreCase(c.serviceType()))
                .toList();
        Map<String, Integer> kinds = new TreeMap<>();
        if (fType != null) ofType.forEach(c -> { if (c.kind() != null) kinds.merge(c.kind(), 1, Integer::sum); });
        List<Card> cards = ofType.stream()
                .filter(c -> fKind == null || fKind.equals(c.kind()))
                .collect(Collectors.toCollection(ArrayList::new));

        // 6. "From" prices.
        if (!cards.isEmpty()) {
            Map<UUID, Object[]> cheapest = new HashMap<>();
            for (Object[] r : itemRepo.findCheapestActive(cards.stream().map(Card::id).toList())) {
                cheapest.put(r[0] instanceof UUID u ? u : UUID.fromString(String.valueOf(r[0])), r);
            }
            cards.replaceAll(c -> {
                Object[] r = cheapest.get(c.id());
                if (r == null) return c;
                return withPrice(c, ((Number) r[1]).longValue(), priceUnit(r[2]));
            });
        }

        cards.sort(comparator(in.sort()));
        List<Card> page = cards.size() > MAX_RESULTS ? cards.subList(0, MAX_RESULTS) : cards;
        Location loc = hasLocation
                ? new Location(label, city, pin, point == null ? null : point.lat(), point == null ? null : point.lng())
                : null;
        return new Result(List.copyOf(page), cards.size(), facets, kinds, type, kind, text, loc);
    }

    /** GPS → "Koramangala, Bengaluru" + city + pincode for the location box. */
    public Optional<GeoLocator.Place> locate(double lat, double lng) {
        return geo.reverse(lat, lng);
    }

    /** Cities where verified vendors are based or serve, most vendors first (location suggestions). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> cities() {
        List<UUID> ids = repo.findVerifiedIds(null, null);
        Map<String, String> display = new HashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        for (ServiceListing l : ids.isEmpty() ? List.<ServiceListing>of() : repo.findAllById(ids)) {
            Set<String> seen = new HashSet<>();
            List<String> all = new ArrayList<>();
            if (l.getHomeCity() != null) all.add(l.getHomeCity());
            if (l.getCities() != null) all.addAll(l.getCities());
            for (String c : all) {
                String n = ServiceCoverage.normalizeCity(c);
                if (n == null || !seen.add(n)) continue;
                counts.merge(n, 1, Integer::sum);
                display.putIfAbsent(n, titleCase(n));
            }
        }
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry::getKey))
                .map(e -> Map.<String, Object>of("city", display.get(e.getKey()), "vendors", e.getValue()))
                .toList();
    }

    // ── helpers ────────────────────────────────────────────

    private GeoLocator.Point vendorPoint(ServiceListing l) {
        if (l.getHomeLat() != null && l.getHomeLng() != null) {
            return new GeoLocator.Point(l.getHomeLat().doubleValue(), l.getHomeLng().doubleValue());
        }
        String pin = ServiceCoverage.normalizePincode(l.getHomePincode());
        if (pin != null) {
            var p = geo.forward(pin);
            if (p.isPresent()) return p.get().point();
        }
        return l.getHomeCity() == null ? null : geo.forward(l.getHomeCity()).map(GeoLocator.Place::point).orElse(null);
    }

    static List<String> terms(String q) {
        if (q == null || q.isBlank()) return List.of();
        return Arrays.stream(q.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+"))
                .filter(t -> t.length() >= 2).limit(8).toList();
    }

    /**
     * Every term must appear in the name, tagline, city, type or sub-category (a banquet hall named
     * "Royal Palace" still matches "banquet"), or, for venues, the locality / address.
     */
    static boolean matchesText(ServiceListing l, List<String> terms) {
        List<String> parts = new ArrayList<>(List.of(
                Objects.toString(l.getBusinessName(), ""), Objects.toString(l.getTagline(), ""),
                Objects.toString(l.getHomeCity(), ""),
                Objects.toString(l.getServiceType(), "").replace('_', ' '),
                kindWords(kindOf(l))));
        if (l instanceof VenueAttributes v) {
            parts.add(Objects.toString(v.getLocality(), ""));
            parts.add(Objects.toString(v.getAddress(), ""));
        }
        String hay = String.join(" ", parts).toLowerCase(Locale.ROOT);
        return terms.stream().allMatch(hay::contains);
    }

    private String priceUnit(Object optionsJson) {
        if (optionsJson == null) return null;
        try {
            JsonNode n = mapper.readTree(String.valueOf(optionsJson));
            String u = n.path("priceUnit").asText(null);
            return u == null || u.isBlank() ? null : u;
        } catch (Exception e) {
            return null;
        }
    }

    private static Card card(ServiceListing l, Double dist, Match m, String note, Long price, String unit) {
        return new Card(l.getId(), l.getVendorSlug(), l.getServiceType(), l.getBusinessName(), l.getTagline(),
                l.getHeroImageUrl(), l.getHomeCity(), l.getAvgRating(), l.getRatingCount(),
                l.getCompletedBookingsCount(), l.getTrustTier(), l.getOutstationCapable(),
                l.getDeliveryRadiusKm(), l.getBookingMode(), price, unit, dist, m, note, kindOf(l));
    }

    private static Card withPrice(Card c, Long price, String unit) {
        return new Card(c.id(), c.vendorSlug(), c.serviceType(), c.businessName(), c.tagline(), c.heroImageUrl(),
                c.homeCity(), c.avgRating(), c.ratingCount(), c.completedBookingsCount(), c.trustTier(),
                c.outstationCapable(), c.deliveryRadiusKm(), c.bookingMode(), price, unit,
                c.distanceKm(), c.match(), c.matchNote(), c.kind());
    }

    static Comparator<Card> comparator(String sort) {
        Comparator<Card> byMatch = Comparator.comparingInt(c -> c.match() == null ? 0 : c.match().ordinal());
        Comparator<Card> byDistance = Comparator.comparing(Card::distanceKm, Comparator.nullsLast(Comparator.naturalOrder()));
        Comparator<Card> byRating = Comparator.comparingDouble(ServiceSearchService::ratingScore).reversed();
        Comparator<Card> byPrice = Comparator.comparing(Card::fromPricePaise, Comparator.nullsLast(Comparator.naturalOrder()));
        Comparator<Card> byTier = Comparator.comparingInt(c -> switch (Objects.toString(c.trustTier(), "")) {
            case "TOP_RATED" -> 0;
            case "VERIFIED" -> 1;
            default -> 2;
        });
        return switch (sort == null ? "" : sort) {
            case "distance" -> byDistance.thenComparing(byMatch).thenComparing(byRating);
            case "rating" -> byRating.thenComparing(byMatch).thenComparing(byDistance);
            case "price" -> byPrice.thenComparing(byMatch).thenComparing(byRating);
            default -> byMatch.thenComparing(byTier).thenComparing(byRating).thenComparing(byDistance);
        };
    }

    /** Rating weighted by how many reviews back it (a lone 5★ doesn't beat 4.8★ from 40 reviews). */
    static double ratingScore(Card c) {
        if (c.avgRating() == null || c.ratingCount() == null || c.ratingCount() == 0) return 0;
        return c.avgRating().doubleValue() * Math.log1p(c.ratingCount());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String titleCase(String s) {
        return Arrays.stream(s.split(" "))
                .map(w -> w.isEmpty() ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1))
                .collect(Collectors.joining(" "));
    }
}
