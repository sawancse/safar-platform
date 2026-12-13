package com.safar.services.service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns pasted text or a CSV into vendor leads. Accepts either
 * <ul>
 *   <li>a CSV/TSV with a header row naming the columns (phone/mobile/number, name/business,
 *       type/category, city, locality/area, notes), or</li>
 *   <li>free text, one vendor per line, e.g. {@code "Sri Balaji Caterers - 98765 43210, Kukatpally"}:
 *       the first Indian mobile number on the line is the phone and the rest is the name.</li>
 * </ul>
 * Only Indian mobiles (10 digits starting 6–9) are accepted, because the invite goes on WhatsApp;
 * landlines are reported as invalid.
 */
public final class LeadImportParser {

    public static final int MAX_LINES = 2000;

    public record Row(int line, String phone, String businessName, String serviceType,
                      String city, String locality, String notes) {}

    public record Rejected(int line, String text, String reason) {}

    public record Result(List<Row> rows, List<Rejected> rejected) {}

    private LeadImportParser() {}

    // A run of digits with optional spaces/dashes/dots and an optional +91 / 0 prefix.
    private static final Pattern NUMBER_RUN = Pattern.compile("(\\+?\\d[\\d\\s\\-.()]{6,}\\d)");

    /** "+91 98765-43210", "098765 43210", "919876543210" → "+919876543210"; anything else → null. */
    public static String normalizeMobile(String raw) {
        if (raw == null) return null;
        String d = raw.replaceAll("\\D", "");
        if (d.length() == 12 && d.startsWith("91")) d = d.substring(2);
        else if (d.length() == 11 && d.startsWith("0")) d = d.substring(1);
        else if (d.length() == 13 && d.startsWith("091")) d = d.substring(3);
        if (d.length() != 10 || d.charAt(0) < '6') return null;
        return "+91" + d;
    }

    public static Result parse(String text) {
        List<Row> rows = new ArrayList<>();
        List<Rejected> rejected = new ArrayList<>();
        if (text == null || text.isBlank()) return new Result(rows, rejected);

        String[] lines = text.replace("\r", "").split("\n");
        if (lines.length > MAX_LINES + 1) {
            throw new IllegalArgumentException("At most " + MAX_LINES + " lines per import; this has " + lines.length);
        }
        int first = 0;
        while (first < lines.length && lines[first].isBlank()) first++;
        if (first == lines.length) return new Result(rows, rejected);

        char sep = lines[first].indexOf('\t') >= 0 ? '\t' : ',';
        Map<String, Integer> header = header(splitCsv(lines[first], sep));

        for (int i = header == null ? first : first + 1; i < lines.length; i++) {
            String line = lines[i];
            if (line.isBlank()) continue;
            int lineNo = i + 1;
            if (header != null) {
                List<String> cells = splitCsv(line, sep);
                String rawPhone = cell(cells, header, "phone");
                String phone = normalizeMobile(rawPhone);
                if (phone == null) phone = firstMobile(line);   // phone column held several numbers
                if (phone == null) {
                    rejected.add(new Rejected(lineNo, trim(line), rawPhone == null || rawPhone.isBlank()
                            ? "no phone number" : "not an Indian mobile number"));
                    continue;
                }
                rows.add(new Row(lineNo, phone, cut(cell(cells, header, "name"), 200), blankToNull(cell(cells, header, "type")),
                        cut(cell(cells, header, "city"), 80), cut(cell(cells, header, "locality"), 120),
                        cut(cell(cells, header, "notes"), 1000)));
            } else {
                String phone = firstMobile(line);
                if (phone == null) {
                    rejected.add(new Rejected(lineNo, trim(line), NUMBER_RUN.matcher(line).find()
                            ? "not an Indian mobile number" : "no phone number"));
                    continue;
                }
                String name = NUMBER_RUN.matcher(line).replaceAll(" ")
                        .replaceAll("(?i)\\b(ph|phone|mob|mobile|call|whatsapp|tel)\\b\\s*[:.]?", " ")
                        .replaceAll("[|;:\\-–,/]+\\s*$", "")
                        .replaceAll("^\\s*[|;:\\-–,/\\d.)]+\\s*", "")
                        .replaceAll("\\s{2,}", " ")
                        .replaceAll("\\s+([,|;])", "$1")
                        .replaceAll("[\\s,|;:\\-–/]+$", "")
                        .trim();
                rows.add(new Row(lineNo, phone, cut(blankToNull(name), 200), null, null, null, null));
            }
        }
        return new Result(rows, rejected);
    }

    private static String firstMobile(String line) {
        Matcher m = NUMBER_RUN.matcher(line);
        while (m.find()) {
            String p = normalizeMobile(m.group(1));
            if (p != null) return p;
        }
        return null;
    }

    private static final Map<String, List<String>> HEADER_NAMES = Map.of(
            "phone", List.of("phone", "mobile", "number", "contact", "phone number", "mobile number", "whatsapp"),
            "name", List.of("name", "business", "business name", "vendor", "company", "shop"),
            "type", List.of("type", "service type", "category", "service"),
            "city", List.of("city", "town"),
            "locality", List.of("locality", "area", "address", "location"),
            "notes", List.of("notes", "note", "remarks", "comment"));

    /** Column index by field, or null when the first line is data rather than a header. */
    private static Map<String, Integer> header(List<String> cells) {
        Map<String, Integer> idx = new HashMap<>();
        for (int c = 0; c < cells.size(); c++) {
            String h = cells.get(c).trim().toLowerCase(Locale.ROOT);
            for (var e : HEADER_NAMES.entrySet()) {
                if (!idx.containsKey(e.getKey()) && e.getValue().contains(h)) idx.put(e.getKey(), c);
            }
        }
        return idx.containsKey("phone") ? idx : null;
    }

    private static String cell(List<String> cells, Map<String, Integer> header, String field) {
        Integer c = header.get(field);
        return c == null || c >= cells.size() ? null : blankToNull(cells.get(c).trim());
    }

    /** Minimal CSV split: handles quoted cells with embedded separators and doubled quotes. */
    static List<String> splitCsv(String line, char sep) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (quoted) {
                if (ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') { cur.append('"'); i++; }
                else if (ch == '"') quoted = false;
                else cur.append(ch);
            } else if (ch == '"') quoted = true;
            else if (ch == sep) { out.add(cur.toString()); cur.setLength(0); }
            else cur.append(ch);
        }
        out.add(cur.toString());
        return out;
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s; }
    private static String cut(String s, int max) { return s == null ? null : s.length() > max ? s.substring(0, max) : s; }
    private static String trim(String s) { return cut(s.trim(), 120); }
}
