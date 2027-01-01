package com.safar.services.service;

import com.safar.services.entity.ServiceListing;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Decides whether a vendor's service area covers a customer location.
 *
 * Rules (most specific wins):
 *  1. Vendor listed service pincodes + customer gave a pincode → pincode must be in the list.
 *  2. Customer gave a city → must be the vendor's home city or one of its extra cities.
 *  3. Vendor set no area at all (no home city, cities or pincodes) → serves everywhere.
 *  A miss becomes ON_REQUEST instead of NOT_SERVED when the vendor travels outstation.
 *
 * Radius (deliveryRadiusKm) is informational only — there are no geo-coordinates
 * for customers yet, so it is not enforced here.
 */
public final class ServiceCoverage {

    public enum Status { SERVED, ON_REQUEST, NOT_SERVED, NEED_LOCATION }

    public record Result(Status status, String message) {
        public boolean served() { return status == Status.SERVED; }
    }

    private static final Pattern PINCODE = Pattern.compile("^[1-9][0-9]{5}$");

    /** Other name or spelling → the one we compare with. Same list as CITY_NAMES in admin/src/lib/cities.ts. */
    private static final Map<String, String> OTHER_NAMES = Map.ofEntries(
            Map.entry("bengaluru", "bangalore"),
            Map.entry("bangaluru", "bangalore"),
            Map.entry("banglore", "bangalore"),
            Map.entry("gurugram", "gurgaon"),
            Map.entry("bombay", "mumbai"),
            Map.entry("madras", "chennai"),
            Map.entry("calcutta", "kolkata"),
            Map.entry("new delhi", "delhi"),
            Map.entry("devghar", "deoghar"),
            Map.entry("mysuru", "mysore"),
            Map.entry("mangaluru", "mangalore"),
            Map.entry("poona", "pune"),
            Map.entry("baroda", "vadodara"),
            Map.entry("banaras", "varanasi"),
            Map.entry("benares", "varanasi"),
            Map.entry("allahabad", "prayagraj"),
            Map.entry("cochin", "kochi"),
            Map.entry("trivandrum", "thiruvananthapuram"),
            Map.entry("vizag", "visakhapatnam"),
            Map.entry("pondicherry", "puducherry"),
            Map.entry("hyderbad", "hyderabad"),
            Map.entry("tribeniganj", "triveniganj"));   // Google Maps writes Triveniganj with a b

    private ServiceCoverage() {}

    public static Result check(ServiceListing l, String city, String pincode) {
        String pin = normalizePincode(pincode);
        String c = normalizeCity(city);
        List<String> pins = l.getServicePincodes() == null ? List.of() : l.getServicePincodes();
        Set<String> cities = servedCities(l);
        boolean outstation = Boolean.TRUE.equals(l.getOutstationCapable());

        if (pins.isEmpty() && cities.isEmpty()) {
            return new Result(Status.SERVED, "Serves all locations");
        }
        if (pin == null && c == null) {
            return new Result(Status.NEED_LOCATION, "Enter your pincode or city to check");
        }

        if (pin != null && !pins.isEmpty()) {
            if (pins.contains(pin)) return new Result(Status.SERVED, "Delivers to " + pin);
            return miss(outstation, "Doesn't deliver to " + pin);
        }
        if (c != null) {
            if (cities.isEmpty() || cities.contains(c)) {
                // Vendor restricts by pincode inside the city — need the pincode to be sure.
                if (!pins.isEmpty()) {
                    return new Result(Status.NEED_LOCATION,
                            "Serves parts of " + display(city) + ". Enter your pincode to confirm");
                }
                return new Result(Status.SERVED, "Serves " + display(city));
            }
            return miss(outstation, "Doesn't serve " + display(city));
        }
        // Only a pincode was given and the vendor has no pincode list — city unknown.
        return new Result(Status.NEED_LOCATION, "Enter your city to check");
    }

    private static Result miss(boolean outstation, String msg) {
        return outstation
                ? new Result(Status.ON_REQUEST, msg + " normally, but travels outstation on request")
                : new Result(Status.NOT_SERVED, msg);
    }

    private static Set<String> servedCities(ServiceListing l) {
        Set<String> out = new LinkedHashSet<>();
        String home = normalizeCity(l.getHomeCity());
        if (home != null) out.add(home);
        if (l.getCities() != null) {
            for (String x : l.getCities()) {
                String n = normalizeCity(x);
                if (n != null) out.add(n);
            }
        }
        return out;
    }

    /** Trim, lowercase; Bengaluru ≡ Bangalore etc. for the common aliases. */
    static String normalizeCity(String city) {
        if (city == null || city.isBlank()) return null;
        String c = city.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        return OTHER_NAMES.getOrDefault(c, c);
    }

    /** Every lowercase name of this city, for database lookups: "Tribeniganj" → tribeniganj, triveniganj. */
    static String[] cityNames(String city) {
        String main = normalizeCity(city);
        if (main == null) return new String[0];
        Set<String> out = new LinkedHashSet<>();
        out.add(main);
        OTHER_NAMES.forEach((other, name) -> { if (name.equals(main)) out.add(other); });
        return out.toArray(String[]::new);
    }

    static String normalizePincode(String pincode) {
        if (pincode == null) return null;
        String p = pincode.replaceAll("\\s+", "");
        return PINCODE.matcher(p).matches() ? p : null;
    }

    /**
     * Cleans a vendor-supplied pincode list: trims, drops invalid entries, de-dupes.
     * Throws if any non-blank entry is not a valid 6-digit Indian pincode.
     */
    public static List<String> cleanPincodes(List<String> raw) {
        if (raw == null) return null;
        Set<String> out = new LinkedHashSet<>();
        List<String> bad = new ArrayList<>();
        for (String r : raw) {
            if (r == null || r.isBlank()) continue;
            String p = normalizePincode(r);
            if (p == null) bad.add(r.trim()); else out.add(p);
        }
        if (!bad.isEmpty()) {
            throw new IllegalArgumentException("Invalid pincode(s): " + String.join(", ", bad));
        }
        return new ArrayList<>(out);
    }

    private static String display(String city) {
        String t = city.trim();
        return t.isEmpty() ? t : Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }
}
