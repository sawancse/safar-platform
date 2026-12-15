package com.safar.hotels.service;

import com.safar.hotels.config.HotelsDisabledException;
import com.safar.hotels.config.HotelsProperties;
import com.safar.hotels.dto.HotelDtos.*;
import com.safar.hotels.supplier.HotelSupplier;
import com.safar.hotels.supplier.HotelSupplierRegistry;
import com.safar.hotels.supplier.HotelSupplyAdapter;
import com.safar.hotels.supplier.model.SupplierModels.*;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;

/** Fans a search out to every active supplier at once, prices each offer, merges and sorts. */
@Service
@Slf4j
public class HotelSearchService {

    static final int MAX_ROOMS = 8;
    static final int MAX_ADULTS_PER_ROOM = 6;
    static final int MAX_NIGHTS = 30;

    private final HotelSupplierRegistry registry;
    private final MarkupService markupService;
    private final HotelsProperties props;
    private final ExecutorService pool = Executors.newFixedThreadPool(4);

    public HotelSearchService(HotelSupplierRegistry registry, MarkupService markupService, HotelsProperties props) {
        this.registry = registry;
        this.markupService = markupService;
        this.props = props;
    }

    @PreDestroy
    void shutdown() {
        pool.shutdownNow();
    }

    /** Throws 503 when the master switch is off or no supplier is active. */
    public void requireEnabled() {
        if (!props.isEnabled()) throw new HotelsDisabledException("Hotel booking is not available yet");
        if (registry.active().isEmpty()) throw new HotelsDisabledException("No hotel supplier is active");
    }

    public record SearchParams(
            String hotelName,
            String city, String countryCode, Double latitude, Double longitude, Integer radiusMeters,
            HotelSupplier supplier, String hotelId,
            LocalDate checkin, LocalDate checkout, int rooms, int adults, List<Integer> childrenAges,
            List<Integer> stars) {}

    /** Radius around an area or landmark ("Gachibowli", "Hyderabad airport"). */
    static final int AREA_RADIUS_METERS = 4000;

    /** Where one supplier call looks: a hotel name, a city, or a point + radius (area label for display). */
    record Where(String hotelName, String city, Double lat, Double lng, Integer radius, String area,
                 String placeId, String region, List<String> pinPrefixes) {
        static Where city(String city) { return new Where(null, city, null, null, null, null, null, null, List.of()); }
        static Where name(String name, String city) { return new Where(name, city, null, null, null, null, null, null, List.of()); }
        static Where around(String city, double lat, double lng, String area) {
            return new Where(null, city, lat, lng, AREA_RADIUS_METERS, area, null, null, List.of());
        }
        /** A whole state, trimmed to the state's own PIN codes when we know them. */
        static Where region(String placeId, String region, String state) {
            return new Where(null, null, null, null, null, null, placeId,
                    IndianPinCodes.displayName(region), IndianPinCodes.prefixesFor(state));
        }
    }

    /**
     * Search by city, area/landmark, hotel name (optionally inside a city), coordinates or one hotel id.
     * Free text in the city box is looked up first: an area ("Gachibowli") is searched around its
     * coordinates; a hotel ("Taj Krishna", "Novotel, Hyderabad") by name; anything else as a city.
     * When that finds nothing, the other readings are tried.
     */
    public HotelSearchResponse search(SearchParams p) {
        requireEnabled();
        validateStay(p.checkin(), p.checkout(), p.rooms(), p.adults(), p.childrenAges());
        String name = blankToNull(p.hotelName());
        String city = blankToNull(p.city());
        boolean hasPoint = p.latitude() != null && p.longitude() != null;
        if (name == null && city == null && !hasPoint && p.hotelId() == null) {
            throw new IllegalArgumentException("Enter a city, an area or a hotel name");
        }

        boolean freeText = name == null && city != null && p.hotelId() == null && !hasPoint;
        if (!freeText) {
            return run(p, new Where(name, city, p.latitude(), p.longitude(), p.radiusMeters(), null, null, null, List.of()));
        }

        List<Where> tries = searchOrder(city, resolvePlace(city, p.countryCode()).orElse(null));

        HotelSearchResponse first = null;
        for (Where w : tries) {
            HotelSearchResponse res = run(p, w);
            if (first == null) first = res;
            if (!res.hotels().isEmpty() || !res.supplierErrors().isEmpty()) return res;
        }
        return first;
    }

    /**
     * The readings of city-box text to try, best first:
     * AREA → around it, then as a city, then as a hotel name;
     * HOTEL / LANDMARK → as a hotel name first ("Novotel, Hyderabad" also names "Novotel Hotel Road"),
     * then around the landmark, then as a city; STATE → the whole state, then as a city;
     * CITY → as a city, then around it, then as a hotel name; unknown → as a city, then as a hotel name.
     */
    static List<Where> searchOrder(String text, PlaceMatch place) {
        PlaceKind kind = place == null ? PlaceKind.OTHER : place.kind();
        List<Where> names = nameGuesses(text).stream().map(g -> Where.name(g[0], g[1])).toList();
        Where around = place == null || (kind != PlaceKind.AREA && kind != PlaceKind.LANDMARK && kind != PlaceKind.CITY) ? null
                : Where.around(place.city(), place.latitude(), place.longitude(),
                        place.city() == null || place.city().equalsIgnoreCase(place.name())
                                ? place.name() : place.name() + ", " + place.city());
        List<Where> tries = new ArrayList<>();
        switch (kind) {
            case AREA -> { tries.add(around); tries.add(Where.city(text)); tries.addAll(names); }
            case STATE -> {
                if (place.placeId() != null) tries.add(Where.region(place.placeId(), place.name(), place.state()));
                tries.add(Where.city(text));
                tries.addAll(names);
            }
            case HOTEL -> { tries.addAll(names); tries.add(Where.city(text)); }
            case LANDMARK -> { tries.addAll(names); tries.add(around); tries.add(Where.city(text)); }
            // A small town ("Calangute") the supplier has no city entry for: around it, then by name
            case CITY -> { tries.add(Where.city(text)); tries.add(around); tries.addAll(names); }
            default -> { tries.add(Where.city(text)); tries.addAll(names); }
        }
        return tries;
    }

    /** First active supplier that can tell what the text names. Never fails the search. */
    private Optional<PlaceMatch> resolvePlace(String text, String countryCode) {
        for (HotelSupplyAdapter a : registry.active()) {
            try {
                Optional<PlaceMatch> m = a.resolvePlace(text, countryCode == null ? "IN" : countryCode);
                if (m.isPresent()) return m;
            } catch (Exception e) {
                log.warn("Place lookup for '{}' failed at {}: {}", text, a.supplier(), e.getMessage());
            }
        }
        return Optional.empty();
    }

    /**
     * Ways to read city-box text as a hotel name: "Taj Krishna, Hyderabad" → (Taj Krishna in Hyderabad),
     * then the whole text anywhere in the country.
     */
    static List<String[]> nameGuesses(String text) {
        List<String[]> out = new ArrayList<>();
        int comma = text.lastIndexOf(',');
        if (comma > 0 && comma < text.length() - 1) {
            String n = text.substring(0, comma).trim();
            String c = text.substring(comma + 1).trim();
            if (n.length() >= MIN_NAME_CHARS && !c.isEmpty()) out.add(new String[]{n, c});
        }
        if (text.length() >= MIN_NAME_CHARS) out.add(new String[]{text, null});
        return out;
    }

    static final int MIN_NAME_CHARS = 3;

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private HotelSearchResponse run(SearchParams p, Where w) {
        String name = w.hotelName();
        String city = w.city();
        if (name != null && name.length() < MIN_NAME_CHARS) {
            throw new IllegalArgumentException("Type at least " + MIN_NAME_CHARS + " letters of the hotel name");
        }
        List<Occupancy> occupancies = occupancies(p.rooms(), p.adults(), p.childrenAges());

        List<HotelSupplyAdapter> targets = p.supplier() != null
                ? List.of(registry.requireActive(p.supplier()))
                : registry.active();

        HotelSearchQuery q = new HotelSearchQuery(
                name, city, p.countryCode() == null ? "IN" : p.countryCode(),
                w.lat(), w.lng(), w.radius(), w.placeId(), w.pinPrefixes(),
                p.hotelId() == null ? null : List.of(p.hotelId()),
                p.checkin(), p.checkout(), occupancies, p.stars(),
                props.getMaxHotelsPerSearch(), props.getCurrency(), props.getGuestNationality());

        Map<HotelSupplyAdapter, Future<List<SupplierHotelRates>>> futures = new LinkedHashMap<>();
        for (HotelSupplyAdapter a : targets) futures.put(a, pool.submit(() -> a.search(q)));

        List<HotelResult> results = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (var e : futures.entrySet()) {
            HotelSupplier s = e.getKey().supplier();
            try {
                for (SupplierHotelRates r : e.getValue().get(props.getLiteapi().getTimeoutSeconds() + 15L, TimeUnit.SECONDS)) {
                    HotelResult hr = toResult(s, r, city);
                    if (hr != null) results.add(hr);
                }
            } catch (ExecutionException ex) {
                Throwable c = ex.getCause() == null ? ex : ex.getCause();
                if (c instanceof IllegalArgumentException iae) throw iae;
                log.warn("Hotel search failed at {}: {}", s, c.getMessage());
                errors.add(s + ": search failed");
            } catch (TimeoutException ex) {
                e.getValue().cancel(true);
                log.warn("Hotel search timed out at {}", s);
                errors.add(s + ": timed out");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                errors.add(s + ": interrupted");
            }
        }
        results.sort(Comparator.comparingLong(HotelResult::fromPricePaise));
        if (results.size() > props.getMaxHotelsPerSearch()) {
            results = new ArrayList<>(results.subList(0, props.getMaxHotelsPerSearch()));
        }
        int nights = (int) ChronoUnit.DAYS.between(p.checkin(), p.checkout());
        return new HotelSearchResponse(results, results.size(), nights,
                targets.stream().map(a -> a.supplier().name()).toList(), errors, name, city, w.area(), w.region());
    }

    private HotelResult toResult(HotelSupplier s, SupplierHotelRates r, String searchedCity) {
        HotelSummary h = r.hotel();
        String city = h != null && h.city() != null ? h.city() : searchedCity;
        Double stars = h == null ? null : h.stars();
        List<RoomOffer> offers = r.offers().stream()
                .map(o -> {
                    MarkupService.Quote quote = markupService.quote(s, city, stars, o.netPaise(), o.suggestedSellingPaise());
                    return new RoomOffer(HotelSupplierRegistry.toOfferId(s, o.supplierOfferId()),
                            o.roomName(), o.boardName(), o.refundable(), quote.sellPaise(),
                            o.payAtHotelPaise(), o.cancelPenalties());
                })
                .sorted(Comparator.comparingLong(RoomOffer::pricePaise))
                .toList();
        if (offers.isEmpty()) return null;
        return new HotelResult(s.name(), r.supplierHotelId(),
                h == null ? null : h.name(), h == null ? null : h.address(), city, stars,
                h == null ? null : h.rating(), h == null ? null : h.reviewCount(),
                h == null ? null : h.latitude(), h == null ? null : h.longitude(),
                h == null ? null : h.photoUrl(),
                offers.get(0).pricePaise(), offers);
    }

    public SupplierHotelContent content(HotelSupplier supplier, String hotelId) {
        requireEnabled();
        return registry.requireActive(supplier).content(hotelId);
    }

    // ── validation + occupancy ─────────────────────────────────────────────

    static void validateStay(LocalDate checkin, LocalDate checkout, int rooms, int adults, List<Integer> childrenAges) {
        if (checkin == null || checkout == null) throw new IllegalArgumentException("checkin and checkout are required");
        if (checkin.isBefore(LocalDate.now())) throw new IllegalArgumentException("checkin cannot be in the past");
        if (!checkout.isAfter(checkin)) throw new IllegalArgumentException("checkout must be after checkin");
        if (ChronoUnit.DAYS.between(checkin, checkout) > MAX_NIGHTS) {
            throw new IllegalArgumentException("a stay can be at most " + MAX_NIGHTS + " nights");
        }
        if (rooms < 1 || rooms > MAX_ROOMS) throw new IllegalArgumentException("rooms must be 1-" + MAX_ROOMS);
        if (adults < rooms) throw new IllegalArgumentException("each room needs at least one adult");
        if (adults > rooms * MAX_ADULTS_PER_ROOM) throw new IllegalArgumentException("too many adults for " + rooms + " room(s)");
        if (childrenAges != null) {
            for (Integer age : childrenAges) {
                if (age == null || age < 0 || age > 17) throw new IllegalArgumentException("child ages must be 0-17");
            }
        }
    }

    /** Spread adults as evenly as possible across rooms; children go round-robin. */
    static List<Occupancy> occupancies(int rooms, int adults, List<Integer> childrenAges) {
        List<List<Integer>> kids = new ArrayList<>();
        for (int i = 0; i < rooms; i++) kids.add(new ArrayList<>());
        if (childrenAges != null) {
            for (int i = 0; i < childrenAges.size(); i++) kids.get(i % rooms).add(childrenAges.get(i));
        }
        List<Occupancy> out = new ArrayList<>();
        for (int i = 0; i < rooms; i++) {
            int a = adults / rooms + (i < adults % rooms ? 1 : 0);
            out.add(new Occupancy(a, kids.get(i)));
        }
        return out;
    }
}
