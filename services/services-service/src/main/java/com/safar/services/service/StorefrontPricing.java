package com.safar.services.service;

import com.safar.services.entity.ServiceItem;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server-side price for a direct storefront booking. Prices always come from the
 * vendor's own ServiceItems — the browser only sends item ids + quantities.
 *
 *   line   = (item.basePricePaise × units + addon) × qty
 *   addon  = per-booking extra from the customer's item choices (e.g. singer "with sound"),
 *            priced from the vendor's item options — see ItemChoices
 *   units  = rental days (inclusive of both dates, min 1) for APPLIANCE_RENTAL, else 1
 *   total  = Σ lines
 *   advance = ADVANCE_PCT (10%) of total (rounded), balance = rest
 *   platformFee = total × commissionPct / 100 (half-up), vendorPayout = total − fee
 */
public final class StorefrontPricing {

    public static final int MAX_QTY_PER_ITEM = 50;
    public static final int ADVANCE_PCT = 10;

    public record Line(UUID itemId, String title, int qty, long unitPaise, int units, long addonPaise,
                       Map<String, Object> choices, long linePaise, String priceUnit) {}

    public record Quote(List<Line> lines, int units, long totalPaise, long advancePaise, long balancePaise,
                        long platformFeePaise, long vendorPayoutPaise) {}

    private StorefrontPricing() {}

    /** Inclusive day count between two dates, min 1. */
    public static int rentalDays(LocalDate start, LocalDate end) {
        if (start == null || end == null || end.isBefore(start)) return 1;
        return (int) ChronoUnit.DAYS.between(start, end) + 1;
    }

    /**
     * @param requested itemId → qty, as sent by the customer (duplicates already merged)
     * @param items     the listing's items, keyed by id
     */
    public static Quote quote(Map<UUID, Integer> requested, Map<UUID, ServiceItem> items,
                              int units, BigDecimal commissionPct) {
        return quote(requested, items, units, commissionPct, null, Map.of());
    }

    /**
     * @param serviceType listing's service type (drives default item choices, e.g. SINGER)
     * @param rawChoices  itemId → the customer's raw choices for that item (may be empty)
     */
    public static Quote quote(Map<UUID, Integer> requested, Map<UUID, ServiceItem> items,
                              int units, BigDecimal commissionPct,
                              String serviceType, Map<UUID, Map<String, String>> rawChoices) {
        if (requested == null || requested.isEmpty()) {
            throw new IllegalArgumentException("Add at least one item to book");
        }
        if (units < 1) throw new IllegalArgumentException("Booking must be at least 1 day");

        List<Line> lines = new ArrayList<>();
        long total = 0;
        for (var e : requested.entrySet()) {
            ServiceItem item = items.get(e.getKey());
            if (item == null) throw new IllegalArgumentException("Item not found for this vendor: " + e.getKey());
            if (!"ACTIVE".equalsIgnoreCase(item.getStatus())) {
                throw new IllegalArgumentException("\"" + item.getTitle() + "\" is not available right now");
            }
            int qty = e.getValue() == null ? 0 : e.getValue();
            // qty is a count (max MAX_QTY_PER_ITEM) or, for per-sq-ft / per-running-ft items, the size
            PriceUnit pu = PriceUnit.forBooking(item, serviceType);
            if (qty < 1 || qty > pu.maxQty()) {
                throw new IllegalArgumentException(pu.outOfRange(item.getTitle()));
            }
            long unit = item.getBasePricePaise() == null ? 0 : item.getBasePricePaise();
            ItemChoices.Resolved ch = ItemChoices.resolve(item, serviceType,
                    rawChoices == null ? null : rawChoices.get(item.getId()));
            long perQty = Math.addExact(Math.multiplyExact(unit, units), ch.addonPaise());
            long line = Math.multiplyExact(perQty, qty);
            total = Math.addExact(total, line);
            lines.add(new Line(item.getId(), item.getTitle(), qty, unit, units, ch.addonPaise(), ch.choices(), line, pu.name()));
        }
        if (total <= 0) throw new IllegalArgumentException("Booking total must be more than ₹0");

        Split s = split(total, commissionPct);
        return new Quote(lines, units, total, s.advancePaise(), s.balancePaise(), s.platformFeePaise(), s.vendorPayoutPaise());
    }

    public record Split(long totalPaise, long advancePaise, long balancePaise, long platformFeePaise, long vendorPayoutPaise) {}

    /** Advance / balance / fee / payout for a total — also used when a vendor revises the quote. */
    public static Split split(long total, BigDecimal commissionPct) {
        if (total <= 0) throw new IllegalArgumentException("Booking total must be more than ₹0");
        long advance = Math.round(total * (ADVANCE_PCT / 100.0));
        BigDecimal pct = commissionPct == null ? BigDecimal.ZERO : commissionPct;
        long fee = BigDecimal.valueOf(total).multiply(pct)
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).longValueExact();
        fee = Math.max(0, Math.min(fee, total));
        return new Split(total, advance, total - advance, fee, total - fee);
    }

    /** Merge duplicate item ids (qty summed), preserving first-seen order. */
    public static Map<UUID, Integer> merge(List<UUID> ids, List<Integer> qtys) {
        Map<UUID, Integer> out = new LinkedHashMap<>();
        for (int i = 0; i < ids.size(); i++) {
            UUID id = ids.get(i);
            if (id == null) continue;
            int q = qtys.get(i) == null ? 0 : qtys.get(i);
            out.merge(id, q, Integer::sum);
        }
        return out;
    }
}
