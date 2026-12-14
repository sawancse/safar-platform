package com.safar.hotels.supplier.liteapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.safar.hotels.supplier.HotelSupplierException;
import com.safar.hotels.supplier.model.SupplierModels.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * Pure JSON → model mapping for LiteAPI v3.0 responses. No I/O, so it is unit-tested
 * against recorded/sample bodies. Parsing is lenient: LiteAPI's docs show some fields as
 * either an object or a one-element array (e.g. offerRetailRate), so both are accepted.
 */
final class LiteApiMapper {

    static final String INR = "INR";

    private LiteApiMapper() {}

    // ── money ───────────────────────────────────────────────────────────────

    /** Rupee decimal → paise, rounded half-up. */
    static long toPaise(double rupees) {
        return BigDecimal.valueOf(rupees).multiply(BigDecimal.valueOf(100))
                .setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    /** First element when node is an array, else the node itself. */
    static JsonNode one(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        if (node.isArray()) return node.isEmpty() ? null : node.get(0);
        return node;
    }

    /**
     * Amount of an {amount, currency} node (or array of them, or a bare number) in paise.
     * Returns 0 when absent. Rejects non-INR amounts: we always ask LiteAPI for INR.
     */
    static long amountPaise(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return 0;
        if (node.isNumber()) return toPaise(node.asDouble());
        JsonNode n = one(node);
        if (n == null || !n.has("amount")) return 0;
        String cur = n.path("currency").asText(INR);
        if (!cur.isBlank() && !INR.equalsIgnoreCase(cur)) {
            throw new HotelSupplierException("LiteAPI returned " + cur + " but we only sell in INR");
        }
        return toPaise(n.path("amount").asDouble());
    }

    // ── /hotels/rates ───────────────────────────────────────────────────────

    static List<SupplierHotelRates> parseRates(JsonNode root) {
        Map<String, HotelSummary> inline = parseHotelSummaries(root.path("hotels"));
        List<SupplierHotelRates> out = new ArrayList<>();
        for (JsonNode h : root.path("data")) {
            String hotelId = h.path("hotelId").asText(null);
            if (hotelId == null) continue;
            List<SupplierOffer> offers = new ArrayList<>();
            for (JsonNode rt : h.path("roomTypes")) {
                try {
                    SupplierOffer o = parseOffer(rt);
                    if (o != null) offers.add(o);
                } catch (HotelSupplierException | ArithmeticException e) {
                    // one bad offer (e.g. non-INR) must not sink the whole search
                }
            }
            if (offers.isEmpty()) continue;
            offers.sort(Comparator.comparingLong(SupplierOffer::netPaise));
            out.add(new SupplierHotelRates(hotelId, inline.get(hotelId), offers));
        }
        return out;
    }

    static SupplierOffer parseOffer(JsonNode roomType) {
        String offerId = roomType.path("offerId").asText(null);
        JsonNode rates = roomType.path("rates");
        if (offerId == null || !rates.isArray() || rates.isEmpty()) return null;

        long ratesNet = 0, ratesSsp = 0, payAtHotel = 0;
        boolean refundable = true;
        LinkedHashSet<String> names = new LinkedHashSet<>();
        List<CancelPenalty> penalties = new ArrayList<>();
        for (JsonNode r : rates) {
            JsonNode retail = r.path("retailRate");
            ratesNet += amountPaise(retail.path("total"));
            ratesSsp += amountPaise(retail.path("suggestedSellingPrice"));
            payAtHotel += payAtHotelPaise(retail.path("taxesAndFees"));
            names.add(r.path("name").asText(roomType.path("name").asText("Room")));
            JsonNode cp = r.path("cancellationPolicies");
            if (!"RFN".equalsIgnoreCase(cp.path("refundableTag").asText(""))) refundable = false;
            penalties.addAll(parsePenalties(cp));
        }
        long offerNet = amountPaise(roomType.path("offerRetailRate"));
        long offerSsp = amountPaise(roomType.path("suggestedSellingPrice"));
        long net = offerNet > 0 ? offerNet : ratesNet;
        long ssp = offerSsp > 0 ? offerSsp : ratesSsp;
        if (net <= 0) return null;

        JsonNode first = rates.get(0);
        String board = first.path("boardName").asText(first.path("boardType").asText(null));
        return new SupplierOffer(offerId, String.join(" + ", names), board, refundable,
                net, ssp, payAtHotel, penalties);
    }

    /** taxesAndFees entries with included:false are paid by the guest at the property. */
    static long payAtHotelPaise(JsonNode taxesAndFees) {
        long sum = 0;
        if (taxesAndFees != null && taxesAndFees.isArray()) {
            for (JsonNode t : taxesAndFees) {
                if (t.has("included") && !t.path("included").asBoolean(true)) sum += lenientPaise(t);
            }
        }
        return sum;
    }

    static List<CancelPenalty> parsePenalties(JsonNode cancellationPolicies) {
        List<CancelPenalty> out = new ArrayList<>();
        for (JsonNode p : cancellationPolicies.path("cancelPolicyInfos")) {
            out.add(new CancelPenalty(p.path("cancelTime").asText(null), lenientPaise(p)));
        }
        return out;
    }

    /**
     * Informational amounts (pay-at-hotel fees, penalties) may be quoted in the hotel's local
     * currency; they must not fail a whole search. Non-INR → 0 (shown as "see policy").
     */
    static long lenientPaise(JsonNode n) {
        try {
            return amountPaise(n);
        } catch (HotelSupplierException e) {
            return 0;
        }
    }

    // ── /data/hotels and inline hotel data ─────────────────────────────────

    static Map<String, HotelSummary> parseHotelSummaries(JsonNode arr) {
        Map<String, HotelSummary> out = new HashMap<>();
        if (arr == null || !arr.isArray()) return out;
        for (JsonNode h : arr) {
            String id = h.path("id").asText(null);
            if (id == null) continue;
            out.put(id, new HotelSummary(
                    id,
                    h.path("name").asText(null),
                    h.path("address").asText(null),
                    h.path("city").asText(null),
                    dbl(h, "stars", "starRating"),
                    dbl(h, "rating"),
                    h.has("reviewCount") ? h.path("reviewCount").asInt() : null,
                    dbl(h, "latitude"),
                    dbl(h, "longitude"),
                    text(h, "main_photo", "thumbnail")));
        }
        return out;
    }

    // ── /data/hotel ─────────────────────────────────────────────────────────

    static SupplierHotelContent parseContent(JsonNode root) {
        JsonNode d = root.path("data");
        if (d.isMissingNode() || d.isNull()) throw new HotelSupplierException("LiteAPI: hotel not found");
        List<String> photos = new ArrayList<>();
        for (JsonNode img : d.path("hotelImages")) {
            String url = text(img, "urlHd", "url");
            if (url != null) photos.add(url);
        }
        if (photos.isEmpty() && text(d, "main_photo") != null) photos.add(text(d, "main_photo"));
        List<String> facilities = new ArrayList<>();
        for (JsonNode f : d.path("hotelFacilities")) {
            String name = f.isTextual() ? f.asText() : text(f, "name", "facility");
            if (name != null) facilities.add(name);
        }
        JsonNode loc = d.path("location");
        JsonNode times = d.path("checkinCheckoutTimes");
        return new SupplierHotelContent(
                d.path("id").asText(null),
                d.path("name").asText(null),
                d.path("hotelDescription").asText(null),
                d.path("address").asText(null),
                d.path("city").asText(null),
                dbl(d, "starRating", "stars"),
                dbl(d, "rating"),
                loc.has("latitude") ? loc.path("latitude").asDouble() : dbl(d, "latitude"),
                loc.has("longitude") ? loc.path("longitude").asDouble() : dbl(d, "longitude"),
                photos,
                facilities,
                text(times, "checkin", "checkin_start"),
                text(times, "checkout"),
                d.path("hotelImportantInformation").asText(null));
    }

    // ── /rates/prebook ──────────────────────────────────────────────────────

    static PrebookResult parsePrebook(JsonNode root) {
        JsonNode d = root.path("data");
        String prebookId = d.path("prebookId").asText(null);
        if (prebookId == null) throw new HotelSupplierException("LiteAPI prebook returned no prebookId");
        String cur = d.path("currency").asText(INR);
        if (!INR.equalsIgnoreCase(cur)) {
            throw new HotelSupplierException("LiteAPI prebook returned " + cur + " but we only sell in INR");
        }

        long payAtHotel = 0;
        boolean refundable = true;
        String roomName = null, board = null;
        int rooms = 0, adults = 0, children = 0;
        List<CancelPenalty> penalties = new ArrayList<>();
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (JsonNode rt : d.path("roomTypes")) {
            for (JsonNode r : rt.path("rates")) {
                rooms++;
                adults += r.path("adultCount").asInt(0);
                children += r.path("childCount").asInt(0);
                payAtHotel += payAtHotelPaise(r.path("retailRate").path("taxesAndFees"));
                names.add(r.path("name").asText("Room"));
                if (board == null) board = r.path("boardName").asText(null);
                JsonNode cp = r.path("cancellationPolicies");
                if (!"RFN".equalsIgnoreCase(cp.path("refundableTag").asText(""))) refundable = false;
                penalties.addAll(parsePenalties(cp));
            }
        }
        if (!names.isEmpty()) roomName = String.join(" + ", names);

        long price = amountPaise(d.path("price"));
        if (price <= 0) throw new HotelSupplierException("LiteAPI prebook returned no price");
        return new PrebookResult(
                prebookId,
                d.path("offerId").asText(null),
                d.path("hotelId").asText(null),
                date(d.path("checkin")),
                date(d.path("checkout")),
                rooms,
                adults,
                children,
                price,
                amountPaise(d.path("suggestedSellingPrice")),
                payAtHotel,
                d.path("priceDifferencePercent").asDouble(0) != 0,
                d.path("cancellationChanged").asBoolean(false),
                d.path("boardChanged").asBoolean(false),
                roomName,
                board,
                names.isEmpty() ? null : refundable,
                penalties);
    }

    // ── /rates/book, /bookings ──────────────────────────────────────────────

    static SupplierBookingResult parseBooking(JsonNode root) {
        JsonNode d = root.path("data");
        if (d.isArray()) d = d.isEmpty() ? d : d.get(0);
        String bookingId = d.path("bookingId").asText(null);
        if (bookingId == null) throw new HotelSupplierException("LiteAPI book returned no bookingId");
        return new SupplierBookingResult(
                bookingId,
                d.path("status").asText("UNKNOWN"),
                d.path("hotelConfirmationCode").asText(null),
                amountPaise(d.path("price")));
    }

    static SupplierCancelResult parseCancel(JsonNode root) {
        JsonNode d = root.path("data");
        String status = d.path("status").asText("");
        boolean cancelled = status.toUpperCase(Locale.ROOT).startsWith("CANCEL");
        return new SupplierCancelResult(
                cancelled,
                status,
                amountPaise(d.path("cancellation_fee")),
                amountPaise(d.path("refund_amount")));
    }

    /** {"error":{"code":4005,"message":"..."}} → code as string, else null. */
    static String errorCode(JsonNode root) {
        JsonNode e = root == null ? null : root.path("error");
        if (e == null || e.isMissingNode() || e.isNull()) return null;
        JsonNode c = e.path("code");
        return c.isMissingNode() || c.isNull() ? null : c.asText();
    }

    static String errorMessage(JsonNode root) {
        JsonNode e = root == null ? null : root.path("error");
        if (e == null || e.isMissingNode()) return null;
        return e.path("message").asText(e.path("description").asText(null));
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private static java.time.LocalDate date(JsonNode n) {
        if (n == null || !n.isTextual() || n.asText().length() < 10) return null;
        try {
            return java.time.LocalDate.parse(n.asText().substring(0, 10));
        } catch (Exception e) {
            return null;
        }
    }

    private static Double dbl(JsonNode n, String... keys) {
        for (String k : keys) {
            JsonNode v = n.path(k);
            if (v.isNumber() || (v.isTextual() && !v.asText().isBlank())) {
                try { return v.asDouble(); } catch (Exception ignored) { }
            }
        }
        return null;
    }

    private static String text(JsonNode n, String... keys) {
        if (n == null) return null;
        for (String k : keys) {
            JsonNode v = n.path(k);
            if (v.isTextual() && !v.asText().isBlank()) return v.asText();
        }
        return null;
    }
}
