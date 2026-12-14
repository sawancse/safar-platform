package com.safar.services.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Occasion + tent-house details a customer gives with a storefront booking.
 * Pure validation (no Spring), so the rules are unit-tested on their own.
 */
public final class EventDetails {

    private EventDetails() {}

    /** Occasions a storefront booking can be tagged with (same keys as the web pickers). */
    public static final Set<String> OCCASIONS = Set.of(
            "WEDDING", "HALDI", "MEHENDI", "SANGEET", "ENGAGEMENT", "RECEPTION", "SHADI_KA_GHAR",
            "BIRTHDAY", "ANNIVERSARY", "BABY_SHOWER", "HOUSEWARMING", "POOJA", "JAGRATA", "NAVRATRI",
            "FESTIVAL", "KITTY_PARTY", "COCKTAIL", "CORPORATE", "BBQ", "FAREWELL", "OTHER");

    /** Functions one tent can be booked for. */
    public static final Set<String> TENT_FUNCTIONS = Set.of(
            "HALDI", "MEHENDI", "SANGEET", "WEDDING", "RECEPTION", "ENGAGEMENT", "JAGRATA", "OTHER");

    public static final Set<String> SITE_TYPES  = Set.of("HOME", "TERRACE", "LAWN", "OPEN_PLOT", "FARMHOUSE", "OTHER");
    public static final Set<String> GROUND_TYPES = Set.of("MUD", "GRASS", "CONCRETE", "OTHER");
    public static final Set<String> POWER        = Set.of("MAINS", "NEED_GENERATOR", "UNSURE");

    public static final int MAX_TENT_DAYS = 10;

    /** null / blank → null; otherwise must be a known occasion. */
    public static String occasion(String raw) {
        String k = key(raw);
        if (k == null) return null;
        if (!OCCASIONS.contains(k)) throw new IllegalArgumentException("Unknown occasion: " + raw);
        return k;
    }

    /** At least one function, all known, no duplicates. */
    public static List<String> tentFunctions(List<String> raw) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (raw != null) {
            for (String r : raw) {
                String k = key(r);
                if (k == null) continue;
                if (!TENT_FUNCTIONS.contains(k)) throw new IllegalArgumentException("Unknown function: " + r);
                out.add(k);
            }
        }
        if (out.isEmpty()) throw new IllegalArgumentException("Pick the functions the tent is for (e.g. Haldi, Wedding)");
        return new ArrayList<>(out);
    }

    /**
     * Site details for the tent house's quote. Everything is optional except the site type;
     * unknown keys are dropped.
     */
    public static Map<String, Object> tentSite(Map<String, Object> raw) {
        Map<String, Object> in = raw == null ? Map.of() : raw;
        Map<String, Object> out = new LinkedHashMap<>();
        String site = key(str(in.get("siteType")));
        if (site == null) throw new IllegalArgumentException("Tell us where the tent goes (home, lawn, terrace, plot…)");
        if (!SITE_TYPES.contains(site)) throw new IllegalArgumentException("Unknown site type: " + in.get("siteType"));
        out.put("siteType", site);
        String ground = key(str(in.get("groundType")));
        if (ground != null) {
            if (!GROUND_TYPES.contains(ground)) throw new IllegalArgumentException("Unknown ground type: " + in.get("groundType"));
            out.put("groundType", ground);
        }
        String power = key(str(in.get("power")));
        if (power != null) {
            if (!POWER.contains(power)) throw new IllegalArgumentException("Unknown power option: " + in.get("power"));
            out.put("power", power);
        }
        Integer area = intOrNull(in.get("areaSqft"), "Area");
        if (area != null) {
            if (area < 50 || area > 500_000) throw new IllegalArgumentException("Area should be between 50 and 5,00,000 sq ft");
            out.put("areaSqft", area);
        }
        Integer guests = intOrNull(in.get("guests"), "Guests");
        if (guests != null) {
            if (guests < 1 || guests > 50_000) throw new IllegalArgumentException("Guests should be between 1 and 50,000");
            out.put("guests", guests);
        }
        return out;
    }

    /** Tent days beyond the vendor's included days, charged per extra day. */
    public record TentDays(int days, int includedDays, int extraDays, long extraDayPaise, long extraPaise) {}

    public static TentDays tentDays(LocalDate setup, LocalDate removal, Integer includedDays, Integer extraDayRupees) {
        int days = StorefrontPricing.rentalDays(setup, removal);
        if (days > MAX_TENT_DAYS) throw new IllegalArgumentException("A tent booking can cover at most " + MAX_TENT_DAYS + " days");
        int included = includedDays == null || includedDays < 1 ? 1 : includedDays;
        int extraDays = Math.max(0, days - included);
        long perDay = extraDayRupees == null || extraDayRupees < 0 ? 0 : extraDayRupees * 100L;
        return new TentDays(days, included, extraDays, perDay, extraDays * perDay);
    }

    private static String key(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return raw.trim().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
    }

    private static String str(Object o) { return o == null ? null : o.toString(); }

    private static Integer intOrNull(Object o, String what) {
        if (o == null || o.toString().isBlank()) return null;
        if (o instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(o.toString().trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(what + " must be a number");
        }
    }
}
