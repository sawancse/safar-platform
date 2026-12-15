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

    /**
     * Search by city, hotel name (optionally inside a city), coordinates or one hotel id.
     * People often type a hotel name in the city box ("Taj Krishna", "Novotel, Hyderabad"):
     * when a plain city search finds nothing, the same text is retried as a hotel name.
     */
    public HotelSearchResponse search(SearchParams p) {
        requireEnabled();
        validateStay(p.checkin(), p.checkout(), p.rooms(), p.adults(), p.childrenAges());
        String name = blankToNull(p.hotelName());
        String city = blankToNull(p.city());
        if (name == null && city == null && (p.latitude() == null || p.longitude() == null) && p.hotelId() == null) {
            throw new IllegalArgumentException("Enter a city or a hotel name");
        }

        HotelSearchResponse res = run(p, name, city);
        boolean plainCitySearch = name == null && city != null && p.hotelId() == null && p.latitude() == null;
        if (plainCitySearch && res.hotels().isEmpty() && res.supplierErrors().isEmpty()) {
            for (String[] guess : nameGuesses(city)) {
                HotelSearchResponse byName = run(p, guess[0], guess[1]);
                if (!byName.hotels().isEmpty()) return byName;
            }
        }
        return res;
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

    private HotelSearchResponse run(SearchParams p, String name, String city) {
        if (name != null && name.length() < MIN_NAME_CHARS) {
            throw new IllegalArgumentException("Type at least " + MIN_NAME_CHARS + " letters of the hotel name");
        }
        List<Occupancy> occupancies = occupancies(p.rooms(), p.adults(), p.childrenAges());

        List<HotelSupplyAdapter> targets = p.supplier() != null
                ? List.of(registry.requireActive(p.supplier()))
                : registry.active();

        HotelSearchQuery q = new HotelSearchQuery(
                name, city, p.countryCode() == null ? "IN" : p.countryCode(),
                p.latitude(), p.longitude(), p.radiusMeters(),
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
                targets.stream().map(a -> a.supplier().name()).toList(), errors, name, city);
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
