package com.safar.services.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Commission an admin set for one vendor, or as a flat rate for everyone between two dates.
 * Which one counts: the vendor's own rate, then the flat rate for the service, then the flat rate for
 * all services, then the standard rate. Read from the database each time, so a change counts at once.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CommissionRules {

    static final BigDecimal MAX_PCT = new BigDecimal("50");
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final String ON_DAY = " AND r.ended_at IS NULL AND r.starts_on <= ? AND (r.ends_on IS NULL OR r.ends_on >= ?) ";

    /** Fixed-price page → the service type of its vendors, so one flat rate covers both. */
    private static final Map<String, String> SERVICE_OF = Map.of("PANDIT_PUJA", "PANDIT", "DESIGNER_CAKE", "CAKE_DESIGNER",
            "EVENT_DECOR", "DECORATOR", "LIVE_MUSIC", "SINGER", "COOK_EVENT", "COOK", "COOK_BOOKING", "COOK");
    static final List<String> SERVICES = List.of("PANDIT", "CAKE_DESIGNER", "DECORATOR", "SINGER", "STAFF_HIRE", "COOK",
            "APPLIANCE_RENTAL", "DRIVER_HIRE", "VENUE", "TENT_HOUSE", "PHOTOGRAPHER", "DJ", "MEHENDI", "MAKEUP_ARTIST",
            "CARPENTER", "INTERIOR_DESIGNER");

    private final JdbcTemplate jdbc;

    /** state: ACTIVE, PLANNED or OVER */
    public record Rule(UUID id, UUID vendorId, String vendorName, String serviceType, BigDecimal pct,
                       LocalDate startsOn, LocalDate endsOn, String note, String state) {}

    public record NewRule(UUID vendorId, String serviceType, BigDecimal pct, LocalDate startsOn, LocalDate endsOn, String note) {}

    /** The rate agreed with this vendor, for a job given today. */
    public Optional<BigDecimal> vendorRate(UUID vendorId) {
        LocalDate today = today();
        return first("SELECT r.pct FROM services.commission_rules r WHERE r.vendor_id = ?" + ON_DAY + "ORDER BY r.created_at DESC LIMIT 1",
                vendorId, today, today);
    }

    /** The same, for the vendor behind a storefront. */
    public Optional<BigDecimal> listingRate(UUID listingId) {
        LocalDate today = today();
        return first("SELECT r.pct FROM services.commission_rules r JOIN chefs.partner_vendors v ON v.id = r.vendor_id "
                + "WHERE v.service_listing_id = ?" + ON_DAY + "ORDER BY r.created_at DESC LIMIT 1", listingId, today, today);
    }

    /** The flat rate for bookings made today. One for this service comes before one for all services. */
    public Optional<BigDecimal> flatRate(String type) {
        LocalDate today = today();
        return first("SELECT r.pct FROM services.commission_rules r WHERE r.vendor_id IS NULL AND (r.service_type IS NULL OR r.service_type = ?)"
                + ON_DAY + "ORDER BY r.service_type NULLS LAST, r.created_at DESC LIMIT 1", serviceOf(type), today, today);
    }

    private Optional<BigDecimal> first(String sql, Object... args) {
        return jdbc.queryForList(sql, BigDecimal.class, args).stream().findFirst();
    }

    static String serviceOf(String type) {
        return type == null ? "" : SERVICE_OF.getOrDefault(type, type);
    }

    public List<Rule> list() {
        LocalDate today = today();
        return jdbc.query("SELECT r.*, v.business_name, v.service_type AS vendor_service FROM services.commission_rules r "
                + "LEFT JOIN chefs.partner_vendors v ON v.id = r.vendor_id ORDER BY r.created_at DESC LIMIT 500", (rs, i) -> {
            LocalDate from = rs.getDate("starts_on").toLocalDate();
            LocalDate to = rs.getDate("ends_on") == null ? null : rs.getDate("ends_on").toLocalDate();
            UUID vendor = rs.getObject("vendor_id", UUID.class);
            String state = rs.getTimestamp("ended_at") != null || (to != null && to.isBefore(today)) ? "OVER"
                    : from.isAfter(today) ? "PLANNED" : "ACTIVE";
            return new Rule(rs.getObject("id", UUID.class), vendor, rs.getString("business_name"),
                    vendor == null ? rs.getString("service_type") : serviceOf(rs.getString("vendor_service")), rs.getBigDecimal("pct"), from, to, rs.getString("note"), state);
        });
    }

    @Transactional
    public UUID add(NewRule n, UUID admin) {
        LocalDate today = today();
        if (n.pct() == null || n.pct().signum() < 0 || n.pct().compareTo(MAX_PCT) > 0) throw new IllegalArgumentException("Commission must be between 0% and 50%");
        if (n.pct().stripTrailingZeros().scale() > 2) throw new IllegalArgumentException("Use at most 2 decimals");
        if (n.startsOn() == null || n.startsOn().isBefore(today)) throw new IllegalArgumentException("The first day can't be in the past");
        if (n.endsOn() != null && n.endsOn().isBefore(n.startsOn())) throw new IllegalArgumentException("The last day is before the first day");
        String service = n.serviceType() == null || n.serviceType().isBlank() ? null : n.serviceType();
        if (n.vendorId() != null) {
            service = null;   // a vendor has one service already
            Integer known = jdbc.queryForObject("SELECT count(*) FROM chefs.partner_vendors WHERE id = ?", Integer.class, n.vendorId());
            if (known == null || known == 0) throw new IllegalArgumentException("Vendor not found");
        } else {
            if (n.endsOn() == null) throw new IllegalArgumentException("A flat rate needs a last day");
            if (service != null && !SERVICES.contains(service)) throw new IllegalArgumentException("Unknown service: " + service);
        }
        // Two admins saving at the same moment must not both get past the overlap check
        jdbc.query("SELECT pg_advisory_xact_lock(68001)", rs -> { });
        Integer clash = jdbc.queryForObject("SELECT count(*) FROM services.commission_rules r WHERE r.ended_at IS NULL "
                + "AND r.vendor_id IS NOT DISTINCT FROM ?::uuid AND r.service_type IS NOT DISTINCT FROM ?::varchar "
                + "AND r.starts_on <= COALESCE(?::date, 'infinity'::date) AND COALESCE(r.ends_on, 'infinity'::date) >= ?::date", Integer.class,
                n.vendorId(), service, n.endsOn() == null ? null : Date.valueOf(n.endsOn()), Date.valueOf(n.startsOn()));
        if (clash != null && clash > 0) throw new IllegalStateException("There is already a rate for these days. End that one first.");
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO services.commission_rules (id, vendor_id, service_type, pct, starts_on, ends_on, note, created_by) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)", id, n.vendorId(), service, n.pct(), Date.valueOf(n.startsOn()),
                n.endsOn() == null ? null : Date.valueOf(n.endsOn()), n.note() == null || n.note().isBlank() ? null : n.note().trim(), admin);
        log.info("Commission rule {}: {}% for {} from {} to {} by admin {}", id, n.pct(),
                n.vendorId() != null ? "vendor " + n.vendorId() : service == null ? "all services" : service, n.startsOn(), n.endsOn(), admin);
        return id;
    }

    /** Stops counting from now. Bookings already made keep their rate. */
    @Transactional
    public void end(UUID id, UUID admin) {
        if (jdbc.update("UPDATE services.commission_rules SET ended_at = now(), ended_by = ? WHERE id = ? AND ended_at IS NULL", admin, id) == 0) {
            throw new IllegalStateException("This rate has already ended. Refresh the page.");
        }
        log.info("Commission rule {} ended by admin {}", id, admin);
    }

    static LocalDate today() {
        return LocalDate.now(INDIA);
    }
}
