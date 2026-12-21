package com.safar.user.verification;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Lenient comparison of an Indian name as typed with the name on an ID or at a bank.
 * Ignores case, punctuation, word order and titles, and accepts initials ("R Kumar"
 * matches "Rajesh Kumar"). Every word of the shorter name must match a word of the
 * longer one, and the shorter one needs at least two words unless the longer one
 * has only one. Names that only share a surname do not match.
 */
public final class NameMatcher {

    private static final Set<String> TITLES = Set.of("MR", "MRS", "MS", "MISS", "DR", "SHRI", "SRI",
            "SMT", "KUMARI", "KM", "MX");

    private NameMatcher() {}

    public static boolean matches(String a, String b) {
        List<String> x = words(a), y = words(b);
        if (x.isEmpty() || y.isEmpty()) return false;
        List<String> shorter = x.size() <= y.size() ? x : y;
        List<String> longer = shorter == x ? y : x;
        if (shorter.size() < Math.min(2, longer.size())) return false;
        List<String> pool = new ArrayList<>(longer);
        int fullWords = 0;
        for (String w : shorter) {
            String hit = pool.stream().filter(p -> p.equals(w)).findFirst()
                    .orElseGet(() -> pool.stream().filter(p -> initialOf(w, p) || initialOf(p, w)).findFirst().orElse(null));
            if (hit == null) return false;
            if (w.length() > 1 && hit.length() > 1) fullWords++;
            pool.remove(hit);
        }
        return fullWords >= 1;
    }

    private static boolean initialOf(String initial, String word) {
        return initial.length() == 1 && word.length() > 1 && word.charAt(0) == initial.charAt(0);
    }

    static List<String> words(String name) {
        if (name == null) return List.of();
        String clean = name.toUpperCase(Locale.ROOT).replaceAll("[^A-Z ]", " ").trim();
        List<String> out = new ArrayList<>();
        for (String w : clean.split("\\s+")) {
            if (!w.isEmpty() && !TITLES.contains(w)) out.add(w);
        }
        return out;
    }
}
