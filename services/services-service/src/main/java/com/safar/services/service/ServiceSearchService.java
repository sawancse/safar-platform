package com.safar.services.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.ServiceListing;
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

    public record Query(String serviceType, String q, String where, String pincode, Double lat, Double lng,
                        LocalDate availableOn, Double minRating, boolean topRatedOnly, boolean includeOnRequest,
                        Integer maxKm, String sort) {}

    public record Card(UUID id, String vendorSlug, String serviceType, String businessName, String tagline,
                       String heroImageUrl, String homeCity, BigDecimal avgRating, Integer ratingCount,
                       Integer completedBookingsCount, String trustTier, Boolean outstationCapable,
                       Integer deliveryRadiusKm, String bookingMode, Long fromPricePaise, String priceUnit,
                       Double distanceKm, Match match, String matchNote) {}

    public record Location(String label, String city, String pincode, Double lat, Double lng) {}

    public record Result(List<Card> results, int total, Map<String, Integer> facets, Location location) {}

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

        // 3. Text + quality filters.
        List<String> terms = terms(in.q());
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

        // 4. Facets per type (before the type filter), then the type filter.
        Map<String, Integer> facets = new TreeMap<>();
        matched.values().forEach(c -> facets.merge(c.serviceType(), 1, Integer::sum));
        String type = blankToNull(in.serviceType());
        List<Card> cards = matched.values().stream()
                .filter(c -> type == null || type.equalsIgnoreCase(c.serviceType()))
                .collect(Collectors.toCollection(ArrayList::new));

        // 5. "From" prices.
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
        return new Result(List.copyOf(page), cards.size(), facets, loc);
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

    /** Every term must appear in the name, tagline, city or type (e.g. "cake", "pandit"). */
    static boolean matchesText(ServiceListing l, List<String> terms) {
        String hay = String.join(" ",
                Objects.toString(l.getBusinessName(), ""), Objects.toString(l.getTagline(), ""),
                Objects.toString(l.getHomeCity(), ""),
                Objects.toString(l.getServiceType(), "").replace('_', ' ')).toLowerCase(Locale.ROOT);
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
                l.getDeliveryRadiusKm(), l.getBookingMode(), price, unit, dist, m, note);
    }

    private static Card withPrice(Card c, Long price, String unit) {
        return new Card(c.id(), c.vendorSlug(), c.serviceType(), c.businessName(), c.tagline(), c.heroImageUrl(),
                c.homeCity(), c.avgRating(), c.ratingCount(), c.completedBookingsCount(), c.trustTier(),
                c.outstationCapable(), c.deliveryRadiusKm(), c.bookingMode(), price, unit,
                c.distanceKm(), c.match(), c.matchNote());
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
