package com.safar.booking.privacy;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds phone numbers, emails and WhatsApp / Telegram links in free text. The same class is kept in
 * messaging-service and services-service (the services share no module): change all copies together.
 *
 * <p>Prices, dates, PIN codes and booking references must pass, so a number split into groups only
 * counts as a phone number when it is not laid out like one of those.
 */
public final class ContactText {

    public static final String HIDDEN = "[hidden until booking is paid]";

    private ContactText() {}

    private static final Pattern EMAIL = Pattern.compile("[\\w.+%-]+\\s?@\\s?[\\w-]+(?:\\.[\\w-]+)*\\.[A-Za-z]{2,}");
    private static final Pattern LINK = Pattern.compile(
            "(?:https?://)?(?:[\\w-]+\\.)*(?:wa\\.me|t\\.me|telegram\\.me|whatsapp\\.com)\\b[^\\s\"'<>)]*",
            Pattern.CASE_INSENSITIVE);

    private static final String SEP = "[\\s.,\\-\\u2010-\\u2015_()*/|\\u200B-\\u200D\\u2060\\uFEFF]{0,3}";
    private static final Pattern PHONE = Pattern.compile(
            "(?<!\\d)(?:(?:\\+|00)?91" + SEP + "|0" + SEP + ")?([6-9](?:" + SEP + "\\d){9})(?!\\d)");
    private static final Pattern DATE = Pattern.compile(
            "(?<!\\d)(?:0?[1-9]|[12]\\d|3[01])[-./](?:0?[1-9]|1[0-2])[-./](?:20)?\\d{2}(?!\\d)|20\\d{2}-\\d{2}-\\d{2}");

    private static final Map<String, String> WORDS = Map.ofEntries(
            Map.entry("zero", "0"), Map.entry("one", "1"), Map.entry("two", "2"), Map.entry("three", "3"),
            Map.entry("four", "4"), Map.entry("five", "5"), Map.entry("six", "6"), Map.entry("seven", "7"),
            Map.entry("eight", "8"), Map.entry("nine", "9"), Map.entry("oh", "0"),
            Map.entry("shunya", "0"), Map.entry("ek", "1"), Map.entry("do", "2"), Map.entry("teen", "3"),
            Map.entry("char", "4"), Map.entry("chaar", "4"), Map.entry("panch", "5"), Map.entry("paanch", "5"),
            Map.entry("che", "6"), Map.entry("chhe", "6"), Map.entry("chah", "6"), Map.entry("chhah", "6"),
            Map.entry("saat", "7"), Map.entry("sat", "7"), Map.entry("aath", "8"), Map.entry("aat", "8"),
            Map.entry("nau", "9"), Map.entry("no", "9"),
            Map.entry("शून्य", "0"), Map.entry("एक", "1"), Map.entry("दो", "2"), Map.entry("तीन", "3"),
            Map.entry("चार", "4"), Map.entry("पांच", "5"), Map.entry("पाँच", "5"), Map.entry("छह", "6"),
            Map.entry("छः", "6"), Map.entry("छे", "6"), Map.entry("सात", "7"), Map.entry("आठ", "8"),
            Map.entry("नौ", "9"));
    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{M}]+|\\d+");
    private static final Pattern GAP = Pattern.compile("[^\\p{L}\\p{M}\\d]{0,4}");

    /** True when the text gives someone a way to be contacted outside BhramanKaro. */
    public static boolean hasContact(String text) {
        return text != null && !text.equals(hide(text));
    }

    /** The text with every phone number, email and chat link replaced. */
    public static String hide(String text) {
        if (text == null || text.isBlank()) return text;
        String out = LINK.matcher(text).replaceAll(Matcher.quoteReplacement(HIDDEN));
        out = EMAIL.matcher(out).replaceAll(Matcher.quoteReplacement(HIDDEN));
        out = hidePhones(out);
        return hideWords(out);
    }

    private static String hidePhones(String text) {
        String digits = asciiDigits(text);   // same length, so positions match the original
        Matcher m = PHONE.matcher(digits);
        StringBuilder out = new StringBuilder();
        int copied = 0;
        int from = 0;
        while (from <= digits.length() && m.find(from)) {
            if (looksLikePhone(m.group(1))) {
                out.append(text, copied, m.start()).append(HIDDEN);
                copied = m.end();
                from = m.end();
            } else {
                from = m.start() + 1;
            }
        }
        return copied == 0 ? text : out.append(text.substring(copied)).toString();
    }

    private static boolean looksLikePhone(String s) {
        String[] g = s.split("\\D+");
        if (g.length == 1) return true;
        if (DATE.matcher(s).find()) return false;
        StringBuilder shape = new StringBuilder();
        boolean rising = true;                 // "8, 9, 10, 11, 12, 13": a list of dates
        boolean anyRound = false;
        boolean allRound = true;
        boolean year = false;
        for (int i = 0; i < g.length; i++) {
            shape.append(g[i].length());
            int v = Integer.parseInt(g[i]);
            if (v > 31 || (i > 0 && v <= Integer.parseInt(g[i - 1]))) rising = false;
            if (g[i].length() >= 3) {
                if (g[i].endsWith("0")) anyRound = true;
                if (!g[i].endsWith("00")) allRound = false;
            }
            if (g[i].matches("20[2-3]\\d")) year = true;
        }
        if (rising) return false;
        boolean usual = switch (shape.toString()) { case "55", "334", "433", "343" -> true; default -> false; };
        if (usual) return !allRound;           // "75000-85000" is a price range
        if (g.length >= 5 && s.length() - 10 >= 4 && !anyRound) return true;   // pairs or single digits
        return !anyRound && !year;             // "7550 560034" is a price and a PIN code
    }

    /** "nine eight seven …", "nau aath saat …", also mixed with digits and "double" / "triple". */
    private static String hideWords(String text) {
        String digits = asciiDigits(text);
        Matcher t = TOKEN.matcher(digits);
        StringBuilder out = new StringBuilder();
        StringBuilder run = new StringBuilder();
        int copied = 0, runStart = -1, runEnd = -1, words = 0, repeat = 1;
        while (true) {
            boolean more = t.find();
            String token = more ? t.group().toLowerCase(java.util.Locale.ROOT) : null;
            boolean near = more && runStart >= 0 && GAP.matcher(digits.substring(runEnd, t.start())).matches();
            int times = "double".equals(token) ? 2 : "triple".equals(token) ? 3 : 0;
            String value = token == null ? null : Character.isDigit(token.charAt(0)) ? token : WORDS.get(token);
            if (runStart >= 0 && (!near || (value == null && times == 0))) {
                if (words >= 3 && run.toString().matches("(?:0|0{0,2}91)?[6-9]\\d{9}|.*[6-9]\\d{9}") && run.length() <= 16) {
                    out.append(text, copied, runStart).append(HIDDEN);
                    copied = runEnd;
                }
                runStart = -1;
            }
            if (!more) break;
            if (value == null && times == 0) continue;
            if (runStart < 0) {
                runStart = t.start();
                run.setLength(0);
                words = 0;
                repeat = 1;
            }
            if (times > 0) {
                repeat = times;
            } else {
                boolean word = !Character.isDigit(token.charAt(0));
                run.append(word || value.length() == 1 ? value.repeat(repeat) : value);
                if (word) words += repeat;
                repeat = 1;
            }
            runEnd = t.end();
        }
        return copied == 0 ? text : out.append(text.substring(copied)).toString();
    }

    /** Hindi and other decimal digits as 0-9, one character for one character. */
    private static String asciiDigits(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int d = c > 127 ? Character.digit(c, 10) : -1;
            b.append(d >= 0 ? (char) ('0' + d) : c);
        }
        return b.toString();
    }
}
