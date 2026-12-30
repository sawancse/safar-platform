package com.safar.services.service;

import com.safar.services.service.ServicePriceList.Entry;
import com.safar.services.service.ServicePriceList.Overrides;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Prices of the fixed-price pages and BhramanKaro's commission on them, as set by an admin.
 * Read from the database each time, so a change counts at once, also when two copies run.
 * A booking keeps the price and commission it was made with.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FixedPriceService {

    static final long MAX_PAISE = 100_000_000;        // ₹10 lakh: catches a typing mistake
    static final long MAX_COMMISSION = 5_000;         // 50%
    static final long MAX_DATE_RATE = 10_000;         // 100%
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final JdbcTemplate jdbc;
    private final CommissionRules rules;

    public record Row(String kind, String key, String label, long standard, long current, boolean changed) {}

    public Overrides overrides() {
        Map<String, Map<String, Long>> m = new HashMap<>();
        jdbc.query("SELECT kind, item_key, amount FROM services.fixed_price_overrides", rs -> {
            m.computeIfAbsent(rs.getString(1), k -> new HashMap<>()).put(rs.getString(2), rs.getLong(3));
        });
        return new Overrides(m);
    }

    /**
     * Current customer prices, kind → key → paise (1/100 percent for the weekend and muhurat extras).
     * Commission is left out: it is not public.
     */
    public Map<String, Map<String, Long>> publicPrices() {
        Map<String, Map<String, Long>> out = new TreeMap<>();
        for (Row r : rows()) {
            if (!ServicePriceList.COMMISSION.equals(r.kind())) {
                out.computeIfAbsent(r.kind(), k -> new TreeMap<>()).put(r.key(), r.current());
            }
        }
        return out;
    }

    public List<Row> rows() {
        Overrides o = overrides();
        List<Row> rows = new ArrayList<>(ServicePriceList.entries().stream().map(e -> row(e, o)).toList());
        String today = LocalDate.now(INDIA).toString();
        o.byKind().getOrDefault(ServicePriceList.MUHURAT_DATE, Map.of()).keySet().stream().filter(d -> d.compareTo(today) >= 0)
                .sorted().forEach(d -> rows.add(row(dateEntry(d), o)));
        return rows;
    }

    /** BhramanKaro's commission on a new booking: today's flat rate if there is one, else the rate for this page. */
    public long commission(String type, long totalPaise) {
        java.math.BigDecimal flat = rules.flatRate(type).orElse(null);
        if (flat != null) return share(totalPaise, flat.movePointRight(2).longValueExact());
        return share(totalPaise, overrides().of(ServicePriceList.COMMISSION, type, ServicePriceList.STANDARD_COMMISSION));
    }

    /** The commission after a booking's price changed: at the rate the booking was made with. */
    public long commissionAtAgreedRate(String type, Long oldTotal, Long oldFee, long newTotal) {
        if (oldTotal == null || oldTotal <= 0 || oldFee == null) return commission(type, newTotal);
        return share(newTotal, Math.round(oldFee * 10_000.0 / oldTotal));
    }

    private static long share(long totalPaise, long hundredthsOfPercent) {
        return totalPaise * hundredthsOfPercent / 10_000;
    }

    @Transactional
    public Row set(String kind, String key, Long amount, UUID admin) {
        Entry e = entry(kind, key);
        if (amount == null) throw new IllegalArgumentException("Enter an amount");
        if (ServicePriceList.COMMISSION.equals(kind)) {
            if (amount < 0 || amount > MAX_COMMISSION) throw new IllegalArgumentException("Commission must be between 0% and 50%");
        } else if (ServicePriceList.WEEKEND.equals(kind) || ServicePriceList.MUHURAT.equals(kind)) {
            if (amount < 0 || amount > MAX_DATE_RATE || amount % 100 != 0) throw new IllegalArgumentException("Use a whole number between 0% and 100%");
        } else if (ServicePriceList.MUHURAT_DATE.equals(kind)) {
            LocalDate today = LocalDate.now(INDIA);
            LocalDate date = LocalDate.parse(key);
            if (date.isBefore(today) || date.isAfter(today.plusYears(2))) throw new IllegalArgumentException("Choose a date in the next two years");
            if (amount != 1) throw new IllegalArgumentException("Unknown value for a muhurat date");
        } else {
            // A cake design and the extras may be free; the thing itself may not.
            long min = switch (kind) { case "CAKE_DESIGN", "FEE", "STAFF_EXTRA_HOUR", ServicePriceList.APPLIANCE_DEPOSIT -> 0; default -> 100; };
            if (amount < min || amount > MAX_PAISE) throw new IllegalArgumentException("The price must be between ₹" + min / 100 + " and ₹10,00,000");
            if (amount % 100 != 0) throw new IllegalArgumentException("Use whole rupees");
        }
        if (amount == e.standard()) return reset(kind, key, admin);
        Long before = current(kind, key);
        if (amount.equals(before)) return row(e, overrides());
        jdbc.update("INSERT INTO services.fixed_price_overrides (kind, item_key, amount, updated_by) VALUES (?, ?, ?, ?) "
                + "ON CONFLICT (kind, item_key) DO UPDATE SET amount = EXCLUDED.amount, updated_by = EXCLUDED.updated_by, updated_at = now()",
                kind, key, amount, admin);
        record(kind, key, before, amount, admin);
        return row(e, overrides());
    }

    /** Back to the standard price. */
    @Transactional
    public Row reset(String kind, String key, UUID admin) {
        Entry e = entry(kind, key);
        Long before = current(kind, key);
        if (before != null) {
            jdbc.update("DELETE FROM services.fixed_price_overrides WHERE kind = ? AND item_key = ?", kind, key);
            record(kind, key, before, null, admin);
        }
        return row(e, overrides());
    }

    private void record(String kind, String key, Long before, Long after, UUID admin) {
        jdbc.update("INSERT INTO services.fixed_price_changes (kind, item_key, old_amount, new_amount, changed_by) VALUES (?, ?, ?, ?, ?)",
                kind, key, before, after, admin);
        log.info("Fixed price {}/{}: {} -> {} by admin {}", kind, key, before, after, admin);
    }

    private Long current(String kind, String key) {
        return overrides().byKind().getOrDefault(kind, Map.of()).get(key);
    }

    private static Entry dateEntry(String isoDate) {
        return new Entry(ServicePriceList.MUHURAT_DATE, isoDate, isoDate, 0);
    }

    private static Entry entry(String kind, String key) {
        if (ServicePriceList.MUHURAT_DATE.equals(kind)) {
            try {
                return dateEntry(LocalDate.parse(key).toString());
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("Unknown date: " + key);
            }
        }
        return ServicePriceList.entries().stream().filter(e -> e.kind().equals(kind) && e.key().equals(key)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown price: " + kind + "/" + key));
    }

    private static Row row(Entry e, Overrides o) {
        long now = o.of(e.kind(), e.key(), e.standard());
        return new Row(e.kind(), e.key(), e.label(), e.standard(), now, now != e.standard());
    }
}
