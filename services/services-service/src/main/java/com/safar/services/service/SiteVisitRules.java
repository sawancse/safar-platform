package com.safar.services.service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Rules for "site-visit" vendor types (V44: CARPENTER, INTERIOR_DESIGNER): the price is only
 * known after the vendor visits and measures, so a request goes
 * INQUIRY → (vendor schedules visit) → vendor quotes → customer pays the advance.
 *
 * Pure static helpers, no Spring, so the rules are unit-tested directly.
 * Plan: _bmad-output/planning-artifacts/architecture-interiors-carpentry.md
 */
public final class SiteVisitRules {

    private SiteVisitRules() {}

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    public static final Set<String> TYPES = Set.of("CARPENTER", "INTERIOR_DESIGNER");

    /** Vendor has until the end of (visit date + this) to send the quote. */
    public static final int QUOTE_DAYS_AFTER_VISIT = 3;
    public static final int MAX_VISIT_DAYS_AHEAD = 60;
    public static final int MAX_START_DAYS_AHEAD = 365;
    /** ₹25 lakh, in paise. */
    public static final long MAX_QUOTE_PAISE = 25_00_000L * 100;
    /** Other storefront types: quote at most this × the listed total. */
    public static final int DEFAULT_QUOTE_MULTIPLE = 5;
    public static final int MIN_NOTES_CHARS = 10;
    public static final int MAX_VISIT_NOTE_CHARS = 300;

    static final Set<String> PROPERTY_TYPES =
            Set.of("APARTMENT", "INDEPENDENT_HOUSE", "VILLA", "OFFICE", "SHOP", "OTHER");
    static final int MAX_BHK = 10;
    static final int MAX_WORK_TYPES = 10;
    static final int MAX_WORK_TYPE_CHARS = 40;
    private static final Pattern HH_MM = Pattern.compile("([01]\\d|2[0-3]):[0-5]\\d");

    public static boolean isSiteVisitType(String serviceType) {
        return serviceType != null && TYPES.contains(serviceType);
    }

    /**
     * Cleans the customer's optional "about the job" details. Unknown keys are dropped.
     * @return the cleaned map, or null when nothing usable was sent
     */
    public static Map<String, Object> cleanJob(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) return null;
        Map<String, Object> out = new LinkedHashMap<>();

        Object pt = raw.get("propertyType");
        if (pt != null && !pt.toString().isBlank()) {
            String v = pt.toString().trim().toUpperCase();
            if (!PROPERTY_TYPES.contains(v)) throw new IllegalArgumentException("Unknown property type: " + pt);
            out.put("propertyType", v);
        }

        Object bhk = raw.get("bhk");
        if (bhk != null && !bhk.toString().isBlank()) {
            int n;
            try {
                n = bhk instanceof Number num ? num.intValue() : Integer.parseInt(bhk.toString().trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("BHK must be a number");
            }
            if (n < 0 || n > MAX_BHK) throw new IllegalArgumentException("BHK must be between 0 and " + MAX_BHK);
            out.put("bhk", n);
        }

        Object wt = raw.get("workTypes");
        if (wt instanceof List<?> list && !list.isEmpty()) {
            List<String> clean = new ArrayList<>();
            for (Object o : list) {
                if (o == null || o.toString().isBlank()) continue;
                String s = o.toString().trim();
                if (s.length() > MAX_WORK_TYPE_CHARS) s = s.substring(0, MAX_WORK_TYPE_CHARS);
                if (!clean.contains(s)) clean.add(s);
            }
            if (clean.size() > MAX_WORK_TYPES) {
                throw new IllegalArgumentException("Pick at most " + MAX_WORK_TYPES + " kinds of work");
            }
            if (!clean.isEmpty()) out.put("workTypes", clean);
        }
        return out.isEmpty() ? null : out;
    }

    /** Site-visit requests must say what needs doing. */
    public static void requireJobDescription(String notes) {
        if (notes == null || notes.trim().length() < MIN_NOTES_CHARS) {
            throw new IllegalArgumentException("Describe the work in a sentence or two, so the vendor knows what to measure");
        }
    }

    public static void validateVisit(LocalDate date, String time, LocalDate today) {
        if (date == null) throw new IllegalArgumentException("Pick the visit date");
        if (date.isBefore(today)) throw new IllegalArgumentException("The visit date can't be in the past");
        if (date.isAfter(today.plusDays(MAX_VISIT_DAYS_AHEAD))) {
            throw new IllegalArgumentException("Schedule the visit within " + MAX_VISIT_DAYS_AHEAD + " days");
        }
        if (time == null || !HH_MM.matcher(time.trim()).matches()) {
            throw new IllegalArgumentException("Visit time must be HH:mm, e.g. 11:00");
        }
    }

    /** The quote is due by 23:59 IST, QUOTE_DAYS_AFTER_VISIT days after the visit. */
    public static OffsetDateTime quoteDueBy(LocalDate visitDate) {
        return visitDate.plusDays(QUOTE_DAYS_AFTER_VISIT).atTime(23, 59).atZone(IST).toOffsetDateTime();
    }

    public static void validateStartDate(LocalDate start, LocalDate today) {
        if (start == null) return;
        if (start.isBefore(today)) throw new IllegalArgumentException("The work start date can't be in the past");
        if (start.isAfter(today.plusDays(MAX_START_DAYS_AHEAD))) {
            throw new IllegalArgumentException("The work start date must be within a year");
        }
    }

    /**
     * Checks a vendor's quote for a REQUEST_FIRST booking.
     * Site-visit types: listed prices are only "from" prices, so there is no multiple cap,
     * only an absolute ceiling, and a changed price needs a note saying what it covers.
     * Every other type keeps the 5× cap.
     */
    public static void checkQuote(String serviceType, long listedPaise, long totalPaise, String note) {
        if (totalPaise < 100) throw new IllegalArgumentException("The quote must be at least ₹1");
        if (isSiteVisitType(serviceType)) {
            if (totalPaise > MAX_QUOTE_PAISE) {
                throw new IllegalArgumentException("Quotes above ₹25 lakh can't be paid online. Contact BhramanKaro support for large projects");
            }
            if (totalPaise != listedPaise && (note == null || note.isBlank())) {
                throw new IllegalArgumentException("Add a note saying what the quote covers (sizes, material, finish)");
            }
            return;
        }
        // Quote-only requests have no listed price to compare with, only the absolute ceiling.
        if (listedPaise <= 0 && totalPaise > MAX_QUOTE_PAISE) {
            throw new IllegalArgumentException("Quotes above ₹25 lakh can't be paid online. Contact BhramanKaro support for large projects");
        }
        if (listedPaise > 0 && totalPaise > listedPaise * DEFAULT_QUOTE_MULTIPLE) {
            throw new IllegalArgumentException("The quote can be at most " + DEFAULT_QUOTE_MULTIPLE
                    + "× the listed price. Decline and ask the customer to rebook if the job changed");
        }
    }
}
