package com.safar.services.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A venue's rate card: which sessions it books, the venue rental per session, guest limits,
 * per-plate menu packages (veg / non-veg) and its spaces. Parsed from the vendor's JSON,
 * validated, and stored whole on venue_attributes.pricing. The same card prices every
 * booking request server-side (the browser's estimate is never trusted).
 *
 * Extras are fixed-price add-ons per event that the customer can tick: tent, stage, decoration…
 *
 * Estimate = max(guests, minGuests) × package per-plate price + rental for the session + extras.
 * Taxes are not added here; the vendor states them in the notes and can revise the quote
 * when accepting the request.
 */
public final class VenueRateCard {

    private VenueRateCard() {}

    public static final List<String> SESSIONS = List.of("LUNCH", "DINNER", "FULL_DAY");
    static final Set<String> PACKAGE_TYPES = Set.of("VEG", "NON_VEG");
    static final Set<String> SPACE_KINDS = Set.of("INDOOR", "OUTDOOR", "POOLSIDE", "TERRACE");
    static final int MAX_PACKAGES = 12;
    static final int MAX_SPACES = 10;
    static final int MAX_EXTRAS = 12;
    static final int MAX_GUESTS_LIMIT = 20_000;
    static final long MIN_PLATE_PAISE = 50_00;           // ₹50
    static final long MAX_PLATE_PAISE = 20_000_00;       // ₹20,000
    static final long MAX_RENTAL_PAISE = 50_00_000_00L;  // ₹50 lakh
    static final long MIN_EXTRA_PAISE = 100_00;          // ₹100
    static final long MAX_EXTRA_PAISE = 50_00_000_00L;   // ₹50 lakh

    public record Pkg(String id, String name, String type, long perPlatePaise, String includes) {}
    public record Space(String name, String kind, int seated, int floating) {}
    public record Extra(String id, String name, long pricePaise, String includes) {}
    public record Card(List<String> sessions, Map<String, Long> rentalPaise, int minGuests, int maxGuests,
                       List<Pkg> packages, boolean cateringOptional, List<Space> spaces, String notes,
                       List<Extra> extras) {

        public Pkg pkg(String id) {
            if (id == null) return null;
            return packages.stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
        }

        public Long cheapest(String type) {
            return packages.stream().filter(p -> p.type().equals(type))
                    .map(Pkg::perPlatePaise).min(Long::compare).orElse(null);
        }
    }

    public record Estimate(int guests, int billableGuests, String packageId, String packageName, String packageType,
                           long perPlatePaise, long foodPaise, long rentalPaise,
                           List<Extra> extras, long extrasPaise, long total) {}

    // ── Parse + validate ────────────────────────────────────

    @SuppressWarnings("unchecked")
    public static Card parse(Map<String, Object> m) {
        if (m == null) throw new IllegalArgumentException("Pricing is required");

        List<String> sessions = new ArrayList<>();
        for (Object o : list(m.get("sessions"))) {
            String s = upper(o);
            if (!SESSIONS.contains(s)) throw new IllegalArgumentException("Sessions must be LUNCH, DINNER or FULL_DAY");
            if (!sessions.contains(s)) sessions.add(s);
        }
        if (sessions.isEmpty()) throw new IllegalArgumentException("Choose at least one session (lunch, dinner or full day)");
        sessions.sort(java.util.Comparator.comparingInt(SESSIONS::indexOf));

        Map<String, Object> rentIn = m.get("rentalPaise") instanceof Map<?, ?> r ? (Map<String, Object>) r : Map.of();
        Map<String, Long> rental = new LinkedHashMap<>();
        for (String s : sessions) {
            long v = longOf(rentIn.get(s), 0, "Rental for " + label(s));
            if (v < 0 || v > MAX_RENTAL_PAISE) throw new IllegalArgumentException("Rental for " + label(s) + " must be between ₹0 and ₹50 lakh");
            rental.put(s, v);
        }

        int minGuests = (int) longOf(m.get("minGuests"), 1, "Minimum guests");
        int maxGuests = (int) longOf(m.get("maxGuests"), 0, "Maximum guests");
        if (minGuests < 1) throw new IllegalArgumentException("Minimum guests must be at least 1");
        if (maxGuests < minGuests) throw new IllegalArgumentException("Maximum guests must be at least the minimum guarantee");
        if (maxGuests > MAX_GUESTS_LIMIT) throw new IllegalArgumentException("Maximum guests can be at most " + MAX_GUESTS_LIMIT);

        List<Object> pkIn = list(m.get("packages"));
        if (pkIn.size() > MAX_PACKAGES) throw new IllegalArgumentException("Add at most " + MAX_PACKAGES + " menu packages");
        List<Pkg> packages = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        int n = 0;
        for (Object o : pkIn) {
            n++;
            if (!(o instanceof Map<?, ?> pm)) throw new IllegalArgumentException("Menu package " + n + " is invalid");
            Map<String, Object> p = (Map<String, Object>) pm;
            String name = trim(p.get("name"));
            if (name == null || name.length() > 60) throw new IllegalArgumentException("Menu package " + n + " needs a name (up to 60 characters)");
            String type = upper(p.get("type"));
            if (!PACKAGE_TYPES.contains(type)) throw new IllegalArgumentException("Menu package \"" + name + "\" must be VEG or NON_VEG");
            long plate = longOf(p.get("perPlatePaise"), -1, "Per-plate price of \"" + name + "\"");
            if (plate < MIN_PLATE_PAISE || plate > MAX_PLATE_PAISE) {
                throw new IllegalArgumentException("Per-plate price of \"" + name + "\" must be between ₹50 and ₹20,000");
            }
            String includes = trim(p.get("includes"));
            if (includes != null && includes.length() > 400) throw new IllegalArgumentException("Keep what \"" + name + "\" includes under 400 characters");
            String id = trim(p.get("id"));
            if (id == null || !id.matches("[a-z0-9-]{1,40}") || ids.contains(id)) {
                int k = packages.size() + 1;
                while (ids.contains("p" + k)) k++;
                id = "p" + k;
            }
            ids.add(id);
            packages.add(new Pkg(id, name, type, plate, includes));
        }

        boolean cateringOptional = Boolean.TRUE.equals(m.get("cateringOptional"));
        if (packages.isEmpty()) {
            if (rental.values().stream().allMatch(v -> v == 0)) {
                throw new IllegalArgumentException("Add a menu package or a venue rental price");
            }
            cateringOptional = true;   // nothing to choose: venue-only bookings
        }

        List<Object> spIn = list(m.get("spaces"));
        if (spIn.size() > MAX_SPACES) throw new IllegalArgumentException("Add at most " + MAX_SPACES + " spaces");
        List<Space> spaces = new ArrayList<>();
        n = 0;
        for (Object o : spIn) {
            n++;
            if (!(o instanceof Map<?, ?> sm)) throw new IllegalArgumentException("Space " + n + " is invalid");
            Map<String, Object> s = (Map<String, Object>) sm;
            String name = trim(s.get("name"));
            if (name == null || name.length() > 60) throw new IllegalArgumentException("Space " + n + " needs a name (up to 60 characters)");
            String kind = upper(s.get("kind"));
            if (kind == null || kind.isEmpty()) kind = "INDOOR";
            if (!SPACE_KINDS.contains(kind)) throw new IllegalArgumentException("Space \"" + name + "\" must be indoor, outdoor, poolside or terrace");
            int seated = (int) longOf(s.get("seated"), 0, "Seating of \"" + name + "\"");
            int floating = (int) longOf(s.get("floating"), 0, "Floating capacity of \"" + name + "\"");
            if (seated < 0 || floating < 0 || seated > MAX_GUESTS_LIMIT || floating > MAX_GUESTS_LIMIT) {
                throw new IllegalArgumentException("Capacity of \"" + name + "\" must be between 0 and " + MAX_GUESTS_LIMIT);
            }
            spaces.add(new Space(name, kind, seated, floating));
        }

        List<Object> exIn = list(m.get("extras"));   // absent on cards saved before extras existed
        if (exIn.size() > MAX_EXTRAS) throw new IllegalArgumentException("Add at most " + MAX_EXTRAS + " extras");
        List<Extra> extras = new ArrayList<>();
        Set<String> extraIds = new HashSet<>();
        n = 0;
        for (Object o : exIn) {
            n++;
            if (!(o instanceof Map<?, ?> em)) throw new IllegalArgumentException("Extra " + n + " is invalid");
            Map<String, Object> e = (Map<String, Object>) em;
            String name = trim(e.get("name"));
            if (name == null || name.length() > 60) throw new IllegalArgumentException("Extra " + n + " needs a name (up to 60 characters)");
            long price = longOf(e.get("pricePaise"), -1, "Price of \"" + name + "\"");
            if (price < MIN_EXTRA_PAISE || price > MAX_EXTRA_PAISE) {
                throw new IllegalArgumentException("Price of \"" + name + "\" must be between ₹100 and ₹50 lakh");
            }
            String includes = trim(e.get("includes"));
            if (includes != null && includes.length() > 400) throw new IllegalArgumentException("Keep what \"" + name + "\" includes under 400 characters");
            String id = trim(e.get("id"));
            if (id == null || !id.matches("[a-z0-9-]{1,40}") || extraIds.contains(id)) {
                int k = extras.size() + 1;
                while (extraIds.contains("x" + k)) k++;
                id = "x" + k;
            }
            extraIds.add(id);
            extras.add(new Extra(id, name, price, includes));
        }

        String notes = trim(m.get("notes"));
        if (notes != null && notes.length() > 1000) throw new IllegalArgumentException("Keep the notes under 1000 characters");

        return new Card(List.copyOf(sessions), rental, minGuests, maxGuests, List.copyOf(packages),
                cateringOptional, List.copyOf(spaces), notes, List.copyOf(extras));
    }

    public static Map<String, Object> toMap(Card c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sessions", c.sessions());
        m.put("rentalPaise", c.rentalPaise());
        m.put("minGuests", c.minGuests());
        m.put("maxGuests", c.maxGuests());
        List<Map<String, Object>> pk = new ArrayList<>();
        for (Pkg p : c.packages()) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("id", p.id());
            x.put("name", p.name());
            x.put("type", p.type());
            x.put("perPlatePaise", p.perPlatePaise());
            if (p.includes() != null) x.put("includes", p.includes());
            pk.add(x);
        }
        m.put("packages", pk);
        m.put("cateringOptional", c.cateringOptional());
        List<Map<String, Object>> sp = new ArrayList<>();
        for (Space s : c.spaces()) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("name", s.name());
            x.put("kind", s.kind());
            x.put("seated", s.seated());
            x.put("floating", s.floating());
            sp.add(x);
        }
        m.put("spaces", sp);
        List<Map<String, Object>> ex = new ArrayList<>();
        for (Extra e : c.extras()) ex.add(extraMap(e));
        m.put("extras", ex);
        if (c.notes() != null) m.put("notes", c.notes());
        return m;
    }

    static Map<String, Object> extraMap(Extra e) {
        Map<String, Object> x = new LinkedHashMap<>();
        x.put("id", e.id());
        x.put("name", e.name());
        x.put("pricePaise", e.pricePaise());
        if (e.includes() != null) x.put("includes", e.includes());
        return x;
    }

    // ── Estimate ────────────────────────────────────────────

    /** @param packageId null = venue only (no catering), allowed when the card says catering is optional */
    public static Estimate estimate(Card c, String session, int guests, String packageId) {
        return estimate(c, session, guests, packageId, List.of());
    }

    /** @param extraIds extras the customer ticked; each is charged once per event */
    public static Estimate estimate(Card c, String session, int guests, String packageId, List<String> extraIds) {
        if (!c.sessions().contains(session)) {
            throw new IllegalArgumentException("This venue doesn't book " + label(session).toLowerCase() + " sessions");
        }
        if (guests < 1) throw new IllegalArgumentException("Enter the number of guests");
        if (guests > c.maxGuests()) throw new IllegalArgumentException("This venue holds at most " + c.maxGuests() + " guests");
        int billable = Math.max(guests, c.minGuests());
        long rental = c.rentalPaise().getOrDefault(session, 0L);

        Pkg p = null;
        if (packageId != null && !packageId.isBlank()) {
            p = c.pkg(packageId.trim());
            if (p == null) throw new IllegalArgumentException("Choose one of the venue's menu packages");
        } else if (!c.cateringOptional()) {
            throw new IllegalArgumentException("Choose a menu package — this venue doesn't allow outside catering");
        }
        long food = p == null ? 0 : billable * p.perPlatePaise();

        List<Extra> chosen = new ArrayList<>();
        long extrasTotal = 0;
        for (String id : new java.util.LinkedHashSet<>(extraIds == null ? List.<String>of() : extraIds)) {
            Extra e = c.extras().stream().filter(x -> x.id().equals(id)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("The venue has changed its extras. Refresh the page and choose again"));
            chosen.add(e);
            extrasTotal += e.pricePaise();
        }
        return new Estimate(guests, p == null ? guests : billable,
                p == null ? null : p.id(), p == null ? null : p.name(), p == null ? null : p.type(),
                p == null ? 0 : p.perPlatePaise(), food, rental,
                List.copyOf(chosen), extrasTotal, food + rental + extrasTotal);
    }

    public static String label(String session) {
        if (session == null) return "Session";
        return switch (session) {
            case "LUNCH" -> "Lunch";
            case "DINNER" -> "Dinner";
            case "FULL_DAY" -> "Full day";
            default -> session;
        };
    }

    // ── helpers ─────────────────────────────────────────────

    private static List<Object> list(Object o) {
        if (o == null) return List.of();
        if (o instanceof List<?> l) return new ArrayList<>(l);
        throw new IllegalArgumentException("Expected a list");
    }

    private static long longOf(Object o, long dflt, String what) {
        if (o == null || (o instanceof String s && s.isBlank())) {
            if (dflt < 0) throw new IllegalArgumentException(what + " is required");
            return dflt;
        }
        if (o instanceof Number num) {
            double d = num.doubleValue();
            if (d != Math.floor(d)) throw new IllegalArgumentException(what + " must be a whole number");
            return num.longValue();
        }
        try {
            return Long.parseLong(o.toString().trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(what + " must be a whole number");
        }
    }

    private static String trim(Object o) {
        if (o == null) return null;
        String s = o.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static String upper(Object o) {
        return o == null ? null : o.toString().trim().toUpperCase(java.util.Locale.ROOT);
    }
}
