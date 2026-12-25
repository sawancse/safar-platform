package com.safar.services.service;

import java.net.URI;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A driver partner's own rate card (driver_attributes.rate_card) and the quote
 * engine that prices a trip from it. Modelled on how the market prices:
 *
 *  - DRIVER ONLY (customer's car, like DriveU): hourly base + extra hour,
 *    night charge, outstation per day + night allowance.
 *  - CAR WITH DRIVER (partner's car, like Savaari): per car, either
 *      PER_KM  – rate/km with a minimum km (per day outstation, per trip local), or
 *      DAILY   – daily rent with km included per day + extra km rate,
 *    plus driver allowance per day and night allowance per night away, and fuel
 *      INCLUDED      – in the km / daily rate,
 *      CUSTOMER_PAYS – customer fills the tank, not on the bill,
 *      BY_MILEAGE    – billed as km ÷ mileage × fuel price.
 *  Tolls, parking and state permits are never in the estimate; the partner adds
 *  what they paid at settlement (pass-through, no GST).
 *
 * The partner can also add photos (per car, plus a general gallery) and one seasonal
 * {@link Offer}: a percentage off the trip price before GST, for trips that start inside
 * its dates. A booking keeps the offer it was quoted with, through to the final bill.
 *
 * The same engine prices the estimate (estimated km) and the final bill (odometer km).
 * Keep in sync with safar-web lib/driver-rates.ts.
 */
public final class DriverRateCard {

    private DriverRateCard() {}

    public static final int GST_DRIVER_ONLY_PCT = 18;   // manpower supply
    public static final int GST_WITH_CAR_PCT    = 5;    // rent-a-cab with driver, no ITC
    public static final int MAX_CARS = 10;
    public static final int MAX_KM_PER_DAY = 1500;
    public static final int MAX_DAYS = 15;

    public static final int MAX_PHOTOS = 8;             // per car, and in the gallery
    public static final int MAX_OFFER_PCT = 50;
    public static final int MAX_OFFER_DAYS = 184;

    /** Photos must be files on our own media storage, never an outside site. */
    private static final Set<String> PHOTO_HOSTS = Set.of("api.bhramankaro.com", "localhost", "d1pei2hufbgxoj.cloudfront.net");

    static final Set<String> CAR_TYPES = Set.of("HATCHBACK", "SEDAN", "SUV", "MUV", "LUXURY", "TEMPO_TRAVELLER");
    static final Set<String> FUEL_TYPES = Set.of("PETROL", "DIESEL", "CNG", "EV");
    static final Set<String> PRICING = Set.of("PER_KM", "DAILY");
    static final Set<String> FUEL_MODES = Set.of("INCLUDED", "CUSTOMER_PAYS", "BY_MILEAGE");

    // ── Rate card ────────────────────────────────────────────

    public record DriverOnly(long hourlyBasePaise, int baseHours, long extraHourPaise, long nightChargePaise,
                             long outstationDayPaise, long nightAllowancePaise) {}

    public record Car(String id, String name, String carType, int seats, String fuelType, boolean ac,
                      String pricing, long perKmPaise, int minKmLocal, int minKmPerDay,
                      long dailyRentPaise, int kmIncludedPerDay, long extraKmPaise,
                      long driverAllowancePaise, long nightAllowancePaise,
                      String fuel, double mileageKmpl, long fuelPricePaise, List<String> photos) {
        /** For booking snapshots, which only need the prices. */
        public Car withoutPhotos() {
            return new Car(id, name, carType, seats, fuelType, ac, pricing, perKmPaise, minKmLocal, minKmPerDay,
                    dailyRentPaise, kmIncludedPerDay, extraKmPaise, driverAllowancePaise, nightAllowancePaise,
                    fuel, mileageKmpl, fuelPricePaise, List.of());
        }
    }

    /** Percentage off trips that start between two dates (both included). */
    public record Offer(String title, int percentOff, LocalDate from, LocalDate to) {
        public boolean covers(LocalDate tripDate) {
            return tripDate != null && !tripDate.isBefore(from) && !tripDate.isAfter(to);
        }
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("title", title);
            m.put("percentOff", percentOff);
            m.put("from", from.toString());
            m.put("to", to.toString());
            return m;
        }
    }

    public record Card(DriverOnly driverOnly, List<Car> cars, String terms, List<String> photos, Offer offer) {
        public Card(DriverOnly driverOnly, List<Car> cars, String terms) { this(driverOnly, cars, terms, List.of(), null); }
        /** The offer for a trip starting on this date, or null. */
        public Offer offerFor(LocalDate tripDate) { return offer != null && offer.covers(tripDate) ? offer : null; }
        public boolean offersDriverOnly() { return driverOnly != null; }
        public Car car(String id) {
            if (cars != null) for (Car c : cars) if (c.id().equals(id)) return c;
            return null;
        }
    }

    /** Validate + normalise a rate card submitted by the partner. Throws IllegalArgumentException. */
    @SuppressWarnings("unchecked")
    public static Card parse(Map<String, Object> m) {
        if (m == null) throw new IllegalArgumentException("Rate card is empty");
        DriverOnly d = null;
        if (m.get("driverOnly") instanceof Map<?, ?> dm && !Boolean.FALSE.equals(dm.get("enabled"))) {
            Map<String, Object> x = (Map<String, Object>) dm;
            d = new DriverOnly(
                    money(x, "hourlyBasePaise", 1, 5_000_00, "Driver-only base price"),
                    intVal(x, "baseHours", 1, 12, "Hours in the base price"),
                    money(x, "extraHourPaise", 0, 1_000_00, "Extra hour rate"),
                    money(x, "nightChargePaise", 0, 2_000_00, "Night charge"),
                    money(x, "outstationDayPaise", 0, 10_000_00, "Outstation per-day rate"),
                    money(x, "nightAllowancePaise", 0, 3_000_00, "Night allowance"));
        }
        List<Car> cars = new ArrayList<>();
        if (m.get("cars") instanceof List<?> list) {
            if (list.size() > MAX_CARS) throw new IllegalArgumentException("Add at most " + MAX_CARS + " cars");
            int i = 0;
            for (Object o : list) {
                i++;
                if (!(o instanceof Map<?, ?> cm)) continue;
                cars.add(parseCar((Map<String, Object>) cm, i));
            }
        }
        if (d == null && cars.isEmpty()) {
            throw new IllegalArgumentException("Offer driver-only service, at least one car, or both");
        }
        String terms = str(m.get("terms"));
        if (terms != null && terms.length() > 1000) throw new IllegalArgumentException("Keep the terms under 1000 characters");
        return new Card(d, List.copyOf(cars), terms, photos(m.get("photos"), "Gallery"), parseOffer(m.get("offer")));
    }

    private static Offer parseOffer(Object o) {
        if (!(o instanceof Map<?, ?> raw)) return null;
        Map<String, Object> x = new LinkedHashMap<>();
        raw.forEach((k, v) -> x.put(String.valueOf(k), v));
        String title = str(x.get("title"));
        if (title == null || title.length() < 3 || title.length() > 60) {
            throw new IllegalArgumentException("Offer: give it a name of 3 to 60 characters");
        }
        int pct = intVal(x, "percentOff", 1, MAX_OFFER_PCT, "Offer: percentage off");
        LocalDate from = date(x.get("from"), "Offer: choose the first trip date");
        LocalDate to = date(x.get("to"), "Offer: choose the last trip date");
        if (to.isBefore(from)) throw new IllegalArgumentException("Offer: the last date is before the first date");
        if (ChronoUnit.DAYS.between(from, to) > MAX_OFFER_DAYS) {
            throw new IllegalArgumentException("Offer: it can run for up to 6 months");
        }
        return new Offer(title, pct, from, to);
    }

    private static LocalDate date(Object o, String error) {
        try { return LocalDate.parse(String.valueOf(o)); } catch (Exception e) { throw new IllegalArgumentException(error); }
    }

    private static List<String> photos(Object o, String label) {
        if (!(o instanceof List<?> list)) return List.of();
        List<String> urls = list.stream().map(DriverRateCard::str).filter(u -> u != null && !u.isEmpty()).distinct().toList();
        if (urls.size() > MAX_PHOTOS) throw new IllegalArgumentException(label + ": add at most " + MAX_PHOTOS + " photos");
        for (String u : urls) {
            if (!isOurPhoto(u)) throw new IllegalArgumentException(label + ": one of the photos could not be added. Please upload it again");
        }
        return urls;
    }

    private static boolean isOurPhoto(String url) {
        try {
            URI u = URI.create(url);
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(java.util.Locale.ROOT);
            boolean scheme = "https".equals(u.getScheme()) || ("http".equals(u.getScheme()) && "localhost".equals(host));
            return url.length() <= 500 && scheme && PHOTO_HOSTS.contains(host)
                    && u.getUserInfo() == null && u.getQuery() == null && u.getFragment() == null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static Car parseCar(Map<String, Object> x, int n) {
        String label = "Car " + n;
        String name = str(x.get("name"));
        if (name == null || name.isBlank()) throw new IllegalArgumentException(label + ": enter the car model");
        if (name.length() > 60) throw new IllegalArgumentException(label + ": car name is too long");
        label = name;
        String id = str(x.get("id"));
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,40}")) id = "car" + n;
        String carType = oneOf(x, "carType", CAR_TYPES, label + ": car type");
        String fuelType = oneOf(x, "fuelType", FUEL_TYPES, label + ": fuel type");
        String pricing = oneOf(x, "pricing", PRICING, label + ": pricing");
        String fuel = oneOf(x, "fuel", FUEL_MODES, label + ": fuel option");
        int seats = intVal(x, "seats", 2, 26, label + ": seats");
        boolean ac = !Boolean.FALSE.equals(x.get("ac"));

        long perKm = 0, daily = 0, extraKm = 0;
        int minLocal = 0, minDay = 0, kmIncl = 0;
        if ("PER_KM".equals(pricing)) {
            perKm = money(x, "perKmPaise", 100, 200_00, label + ": rate per km");
            minLocal = intVal(x, "minKmLocal", 0, 300, label + ": minimum km for a local trip");
            minDay = intVal(x, "minKmPerDay", 0, 500, label + ": minimum km per outstation day");
        } else {
            daily = money(x, "dailyRentPaise", 100_00, 1_00_000_00, label + ": daily rent");
            kmIncl = intVal(x, "kmIncludedPerDay", 0, MAX_KM_PER_DAY, label + ": km included per day");
            extraKm = money(x, "extraKmPaise", 0, 200_00, label + ": extra km rate");
        }
        long da = money(x, "driverAllowancePaise", 0, 3_000_00, label + ": driver allowance");
        long na = money(x, "nightAllowancePaise", 0, 3_000_00, label + ": night allowance");
        double kmpl = 0;
        long fuelPrice = 0;
        if ("BY_MILEAGE".equals(fuel)) {
            kmpl = dbl(x, "mileageKmpl", 1, 60, label + ": mileage (km per litre" + ("EV".equals(fuelType) ? "/kWh" : "") + ")");
            fuelPrice = money(x, "fuelPricePaise", 5_00, 250_00, label + ": fuel price per litre" + ("EV".equals(fuelType) ? "/kWh" : ""));
        }
        return new Car(id, name.trim(), carType, seats, fuelType, ac, pricing, perKm, minLocal, minDay,
                daily, kmIncl, extraKm, da, na, fuel, kmpl, fuelPrice, photos(x.get("photos"), label));
    }

    /** Rate card back to plain JSON (stored and served). */
    public static Map<String, Object> toMap(Card c) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (c.driverOnly() != null) {
            DriverOnly d = c.driverOnly();
            Map<String, Object> dm = new LinkedHashMap<>();
            dm.put("enabled", true);
            dm.put("hourlyBasePaise", d.hourlyBasePaise());
            dm.put("baseHours", d.baseHours());
            dm.put("extraHourPaise", d.extraHourPaise());
            dm.put("nightChargePaise", d.nightChargePaise());
            dm.put("outstationDayPaise", d.outstationDayPaise());
            dm.put("nightAllowancePaise", d.nightAllowancePaise());
            m.put("driverOnly", dm);
        }
        List<Map<String, Object>> cars = new ArrayList<>();
        for (Car car : c.cars()) cars.add(carMap(car));
        m.put("cars", cars);
        if (c.terms() != null) m.put("terms", c.terms());
        if (!c.photos().isEmpty()) m.put("photos", c.photos());
        if (c.offer() != null) m.put("offer", c.offer().toMap());
        return m;
    }

    static Map<String, Object> carMap(Car car) {
        Map<String, Object> cm = new LinkedHashMap<>();
        cm.put("id", car.id());
        cm.put("name", car.name());
        cm.put("carType", car.carType());
        cm.put("seats", car.seats());
        cm.put("fuelType", car.fuelType());
        cm.put("ac", car.ac());
        cm.put("pricing", car.pricing());
        if ("PER_KM".equals(car.pricing())) {
            cm.put("perKmPaise", car.perKmPaise());
            cm.put("minKmLocal", car.minKmLocal());
            cm.put("minKmPerDay", car.minKmPerDay());
        } else {
            cm.put("dailyRentPaise", car.dailyRentPaise());
            cm.put("kmIncludedPerDay", car.kmIncludedPerDay());
            cm.put("extraKmPaise", car.extraKmPaise());
        }
        cm.put("driverAllowancePaise", car.driverAllowancePaise());
        cm.put("nightAllowancePaise", car.nightAllowancePaise());
        cm.put("fuel", car.fuel());
        if ("BY_MILEAGE".equals(car.fuel())) {
            cm.put("mileageKmpl", car.mileageKmpl());
            cm.put("fuelPricePaise", car.fuelPricePaise());
        }
        if (!car.photos().isEmpty()) cm.put("photos", car.photos());
        return cm;
    }

    // ── Quote engine ─────────────────────────────────────────

    /** service: DRIVER_ONLY | WITH_CAR; mode: LOCAL | OUTSTATION. hours for LOCAL, days for OUTSTATION. */
    public record Trip(String service, String carId, String mode, int hours, int days, int km, String pickupSlot) {}

    public record Line(String label, long paise) {}

    public record Estimate(List<Line> lines, long subtotal, int gstPct, long gst, long total, List<String> notes) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            List<Map<String, Object>> ls = new ArrayList<>();
            for (Line l : lines) ls.add(Map.of("label", l.label(), "paise", l.paise()));
            m.put("lines", ls);
            m.put("subtotal", subtotal);
            m.put("gstPct", gstPct);
            m.put("gst", gst);
            m.put("total", total);
            m.put("notes", notes);
            return m;
        }
    }

    public static Estimate estimate(Card card, Trip t) {
        return estimate(card, t, null);
    }

    /** @param offer the offer this trip gets ({@link Card#offerFor}), or null for full price */
    public static Estimate estimate(Card card, Trip t, Offer offer) {
        boolean local = "LOCAL".equals(t.mode());
        if (!local && !"OUTSTATION".equals(t.mode())) throw new IllegalArgumentException("Choose in-city or outstation");
        int days = local ? 1 : t.days();
        if (!local && (days < 1 || days > MAX_DAYS)) throw new IllegalArgumentException("Outstation trips are 1 to " + MAX_DAYS + " days");
        if (local && (t.hours() < 1 || t.hours() > 16)) throw new IllegalArgumentException("In-city trips are 1 to 16 hours");
        if (t.km() < 0 || t.km() > (long) MAX_KM_PER_DAY * days) throw new IllegalArgumentException("Check the distance (km)");
        int nights = days - 1;
        List<Line> lines = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        int gstPct;

        if ("DRIVER_ONLY".equals(t.service())) {
            DriverOnly d = card.driverOnly();
            if (d == null) throw new IllegalArgumentException("This partner doesn't offer a driver for your car");
            gstPct = GST_DRIVER_ONLY_PCT;
            if (local) {
                lines.add(new Line("Driver, first " + d.baseHours() + " hrs", d.hourlyBasePaise()));
                int extra = Math.max(0, t.hours() - d.baseHours());
                if (extra > 0) lines.add(new Line("Extra " + extra + " hr" + (extra > 1 ? "s" : "") + " × " + rupees(d.extraHourPaise()), extra * d.extraHourPaise()));
                if (d.nightChargePaise() > 0 && DriverHirePricing.isNightShift(t.pickupSlot(), t.hours())) {
                    lines.add(new Line("Night charge", d.nightChargePaise()));
                }
            } else {
                if (d.outstationDayPaise() <= 0) throw new IllegalArgumentException("This partner's drivers don't take outstation trips");
                lines.add(new Line("Driver, " + days + " day" + (days > 1 ? "s" : "") + " × " + rupees(d.outstationDayPaise()), days * d.outstationDayPaise()));
                if (nights > 0 && d.nightAllowancePaise() > 0) {
                    lines.add(new Line("Night allowance, " + nights + " × " + rupees(d.nightAllowancePaise()), nights * d.nightAllowancePaise()));
                }
            }
            notes.add("Your car. Fuel, tolls and parking are paid by you.");
        } else if ("WITH_CAR".equals(t.service())) {
            Car c = card.car(t.carId());
            if (c == null) throw new IllegalArgumentException("Choose one of the partner's cars");
            gstPct = GST_WITH_CAR_PCT;
            if ("PER_KM".equals(c.pricing())) {
                int min = local ? c.minKmLocal() : c.minKmPerDay() * days;
                int chargeable = Math.max(t.km(), min);
                String why = chargeable > t.km() ? " (minimum " + min + " km)" : "";
                lines.add(new Line(chargeable + " km × " + rupees(c.perKmPaise()) + why, chargeable * c.perKmPaise()));
            } else {
                lines.add(new Line("Car rent, " + days + " day" + (days > 1 ? "s" : "") + " × " + rupees(c.dailyRentPaise())
                        + " (" + c.kmIncludedPerDay() * days + " km included)", days * c.dailyRentPaise()));
                int extraKm = Math.max(0, t.km() - c.kmIncludedPerDay() * days);
                if (extraKm > 0) lines.add(new Line("Extra " + extraKm + " km × " + rupees(c.extraKmPaise()), extraKm * c.extraKmPaise()));
            }
            if (c.driverAllowancePaise() > 0) {
                lines.add(new Line("Driver allowance, " + days + " day" + (days > 1 ? "s" : "") + " × " + rupees(c.driverAllowancePaise()), days * c.driverAllowancePaise()));
            }
            if (nights > 0 && c.nightAllowancePaise() > 0) {
                lines.add(new Line("Night allowance, " + nights + " × " + rupees(c.nightAllowancePaise()), nights * c.nightAllowancePaise()));
            }
            switch (c.fuel()) {
                case "INCLUDED" -> notes.add("Fuel included.");
                case "CUSTOMER_PAYS" -> notes.add("Fuel not included: you pay for fuel at the pump.");
                default -> {
                    long fuel = Math.round(t.km() / c.mileageKmpl() * c.fuelPricePaise());
                    String unit = "EV".equals(c.fuelType()) ? "kWh" : "L";
                    lines.add(new Line("Fuel, " + t.km() + " km ÷ " + trimNum(c.mileageKmpl()) + " km/" + unit
                            + " × " + rupees(c.fuelPricePaise()) + "/" + unit, fuel));
                }
            }
            notes.add("Tolls, parking and state permits are extra, at actuals.");
        } else {
            throw new IllegalArgumentException("Choose driver only or car with driver");
        }

        long subtotal = lines.stream().mapToLong(Line::paise).sum();
        if (offer != null) {
            long off = Math.round(subtotal * offer.percentOff() / 100.0);
            lines.add(new Line(offer.title() + " (" + offer.percentOff() + "% off)", -off));
            subtotal -= off;
        }
        long gst = Math.round(subtotal * gstPct / 100.0);
        return new Estimate(List.copyOf(lines), subtotal, gstPct, gst, subtotal + gst, List.copyOf(notes));
    }

    // ── helpers ──────────────────────────────────────────────

    static String rupees(long paise) {
        if (paise < 0) return "-" + rupees(-paise);
        long r = paise / 100, p = paise % 100;
        String s = String.format(java.util.Locale.ENGLISH, "%,d", r);
        return "₹" + (p == 0 ? s : s + "." + String.format("%02d", p));
    }

    private static String trimNum(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    private static String str(Object o) { return o == null ? null : o.toString().trim(); }

    private static String oneOf(Map<String, Object> x, String k, Set<String> allowed, String what) {
        String v = str(x.get(k));
        if (v == null || !allowed.contains(v)) throw new IllegalArgumentException("Choose " + what);
        return v;
    }

    private static long money(Map<String, Object> x, String k, long min, long max, String what) {
        long v = x.get(k) instanceof Number n ? Math.round(n.doubleValue()) : parseLong(str(x.get(k)));
        if (v < min || v > max) {
            throw new IllegalArgumentException(what + " must be between " + rupees(min) + " and " + rupees(max));
        }
        return v;
    }

    private static int intVal(Map<String, Object> x, String k, int min, int max, String what) {
        long v = x.get(k) instanceof Number n ? n.longValue() : parseLong(str(x.get(k)));
        if (v < min || v > max) throw new IllegalArgumentException(what + " must be between " + min + " and " + max);
        return (int) v;
    }

    private static double dbl(Map<String, Object> x, String k, double min, double max, String what) {
        double v;
        if (x.get(k) instanceof Number n) v = n.doubleValue();
        else {
            try { v = Double.parseDouble(str(x.get(k))); } catch (Exception e) { v = -1; }
        }
        if (v < min || v > max) throw new IllegalArgumentException(what + " must be between " + trimNum(min) + " and " + trimNum(max));
        return Math.round(v * 10) / 10.0;
    }

    private static long parseLong(String s) {
        if (s == null || s.isBlank()) return 0;
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return -1; }
    }
}
