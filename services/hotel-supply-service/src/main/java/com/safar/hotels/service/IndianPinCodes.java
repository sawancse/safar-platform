package com.safar.hotels.service;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import static java.util.Map.entry;

/**
 * Leading digits of Indian PIN codes per state / union territory, used to drop hotels just over
 * a state border from a whole-state search (the supplier searches the state's bounding box).
 *
 * Approximate on purpose: where states share a range (Goa inside Maharashtra's 40, Uttarakhand
 * inside Uttar Pradesh's 2x) the bigger state keeps the shared range, so some leakage remains
 * there, but a hotel is never dropped from its own state.
 */
final class IndianPinCodes {

    private IndianPinCodes() {}

    private static final Map<String, List<String>> BY_STATE = Map.ofEntries(
            entry("delhi", List.of("11")),
            entry("nctofdelhi", List.of("11")),
            entry("haryana", List.of("12", "13")),
            entry("punjab", List.of("14", "15", "16")),
            entry("chandigarh", List.of("16")),
            entry("himachalpradesh", List.of("17")),
            entry("jammuandkashmir", List.of("18", "19")),
            entry("ladakh", List.of("194")),
            entry("uttarpradesh", List.of("20", "21", "22", "23", "24", "25", "26", "27", "28")),
            entry("uttarakhand", List.of("244", "246", "247", "248", "249", "262", "263")),
            entry("uttaranchal", List.of("244", "246", "247", "248", "249", "262", "263")),
            entry("rajasthan", List.of("30", "31", "32", "33", "34")),
            entry("gujarat", List.of("36", "37", "38", "39")),
            entry("dadraandnagarhavelianddamananddiu", List.of("396", "362")),
            entry("maharashtra", List.of("40", "41", "42", "43", "44")),
            entry("goa", List.of("403")),
            entry("madhyapradesh", List.of("45", "46", "47", "48")),
            entry("chhattisgarh", List.of("49")),
            entry("telangana", List.of("50")),
            entry("andhrapradesh", List.of("51", "52", "53")),
            entry("karnataka", List.of("56", "57", "58", "59")),
            entry("tamilnadu", List.of("60", "61", "62", "63", "64")),
            entry("puducherry", List.of("605", "607", "609", "533", "673")),
            entry("pondicherry", List.of("605", "607", "609", "533", "673")),
            entry("kerala", List.of("67", "68", "69")),
            entry("keralam", List.of("67", "68", "69")),
            entry("lakshadweep", List.of("682")),
            entry("westbengal", List.of("70", "71", "72", "73", "74")),
            entry("sikkim", List.of("737")),
            entry("andamanandnicobarislands", List.of("744")),
            entry("odisha", List.of("75", "76", "77")),
            entry("orissa", List.of("75", "76", "77")),
            entry("assam", List.of("78")),
            entry("arunachalpradesh", List.of("790", "791", "792")),
            entry("meghalaya", List.of("793", "794")),
            entry("manipur", List.of("795")),
            entry("mizoram", List.of("796")),
            entry("nagaland", List.of("797", "798")),
            entry("tripura", List.of("799")),
            entry("bihar", List.of("80", "81", "82", "83", "84", "85")),
            entry("jharkhand", List.of("81", "82", "83", "84", "85")));

    /** Names the place data uses that travellers don't search by: shown as the familiar name. */
    private static final Map<String, String> DISPLAY = Map.of(
            "keralam", "Kerala");

    /** PIN prefixes for a state name ("Kerala", "Keralam", "Himachal Pradesh"); empty if unknown. */
    static List<String> prefixesFor(String state) {
        if (state == null) return List.of();
        return BY_STATE.getOrDefault(key(state), List.of());
    }

    /** The familiar name for a state ("Keralam" → "Kerala"); anything else unchanged. */
    static String displayName(String state) {
        return state == null ? null : DISPLAY.getOrDefault(key(state), state);
    }

    private static String key(String state) {
        return state.toLowerCase(Locale.ROOT).replace("&", "and").replaceAll("[^a-z]", "");
    }
}
