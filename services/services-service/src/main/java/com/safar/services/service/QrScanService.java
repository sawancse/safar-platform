package com.safar.services.service;

import com.safar.services.repository.ServiceListingRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * "Scan to book" QR stands (bhramankaro.com/q/{s|l}/{key}).
 * kind S = service vendor or venue, key = vendor slug (owner = ServiceListing.vendorUserId).
 * kind L = stay listing (hotel / home / PG), key = listing id (owner = hostId from listing-service).
 * Scans are counted per owner so vendors and hosts see how many people scanned their QR.
 */
@Slf4j
@Service
public class QrScanService {

    public record Scan(boolean recorded) {}

    public record TargetStats(String kind, String key, long scans, long uniqueVisitors, long last7Days, Instant lastScanAt) {}

    private static final Pattern SLUG = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,119}");
    private static final Pattern HASH = Pattern.compile("[A-Fa-f0-9]{16,64}");
    /** The same visitor scanning the same QR again within this window counts once. */
    static final long REPEAT_WINDOW_MINUTES = 30;
    private static final int OWNER_CACHE_MAX = 2000;

    private final JdbcTemplate jdbc;
    private final ServiceListingRepository listingRepo;
    private final RestTemplate http = new RestTemplate();
    private final String listingServiceUrl;
    private final Map<String, Optional<UUID>> ownerCache = new ConcurrentHashMap<>();

    public QrScanService(JdbcTemplate jdbc, ServiceListingRepository listingRepo,
                         @Value("${services.listing-service.url:http://localhost:8083}") String listingServiceUrl) {
        this.jdbc = jdbc;
        this.listingRepo = listingRepo;
        this.listingServiceUrl = listingServiceUrl;
    }

    /** Records a scan. Unknown targets and malformed input are ignored (recorded = false), never an error. */
    public Scan record(String kindRaw, String key, String visitorHash) {
        String kind = normalizeKind(kindRaw);
        if (kind == null || key == null || !SLUG.matcher(key).matches()) return new Scan(false);
        String visitor = visitorHash != null && HASH.matcher(visitorHash).matches() ? visitorHash.toLowerCase(Locale.ROOT) : null;

        Optional<UUID> owner = ownerOf(kind, key);
        if (owner.isEmpty()) return new Scan(false);

        if (visitor != null) {
            Integer recent = jdbc.queryForObject(
                    "SELECT count(*) FROM services.qr_scans WHERE kind = ? AND target_key = ? AND visitor_hash = ? " +
                    "AND scanned_at > now() - make_interval(mins => ?)",
                    Integer.class, kind, key, visitor, (int) REPEAT_WINDOW_MINUTES);
            if (recent != null && recent > 0) return new Scan(false);
        }
        jdbc.update("INSERT INTO services.qr_scans (kind, target_key, owner_user_id, visitor_hash) VALUES (?, ?, ?, ?)",
                kind, key, owner.get(), visitor);
        return new Scan(true);
    }

    /** Scan counts for every QR the user owns, busiest first. */
    public List<TargetStats> statsFor(UUID ownerId) {
        return jdbc.query(
                "SELECT kind, target_key, count(*) AS scans, count(DISTINCT visitor_hash) AS uniq, " +
                "count(*) FILTER (WHERE scanned_at > now() - interval '7 days') AS last7, max(scanned_at) AS last_at " +
                "FROM services.qr_scans WHERE owner_user_id = ? GROUP BY kind, target_key ORDER BY scans DESC",
                (rs, i) -> {
                    Timestamp last = rs.getTimestamp("last_at");
                    return new TargetStats(rs.getString("kind"), rs.getString("target_key"), rs.getLong("scans"),
                            rs.getLong("uniq"), rs.getLong("last7"), last == null ? null : last.toInstant());
                },
                ownerId);
    }

    static String normalizeKind(String k) {
        if (k == null) return null;
        return switch (k.trim().toUpperCase(Locale.ROOT)) {
            case "S" -> "S";
            case "L" -> "L";
            default -> null;
        };
    }

    Optional<UUID> ownerOf(String kind, String key) {
        String cacheKey = kind + ":" + key;
        Optional<UUID> cached = ownerCache.get(cacheKey);
        if (cached != null && cached.isPresent()) return cached;
        Optional<UUID> owner = "S".equals(kind) ? vendorOwner(key) : hostOwner(key);
        if (owner.isPresent()) {
            if (ownerCache.size() >= OWNER_CACHE_MAX) ownerCache.clear();
            ownerCache.put(cacheKey, owner);
        }
        return owner;
    }

    private Optional<UUID> vendorOwner(String slug) {
        return listingRepo.findByVendorSlug(slug).map(l -> l.getVendorUserId());
    }

    @SuppressWarnings("rawtypes")
    private Optional<UUID> hostOwner(String listingId) {
        UUID id;
        try { id = UUID.fromString(listingId); } catch (IllegalArgumentException e) { return Optional.empty(); }
        try {
            Map body = http.getForObject(listingServiceUrl + "/api/v1/listings/" + id, Map.class);
            Object host = body == null ? null : body.get("hostId");
            return host == null ? Optional.empty() : Optional.of(UUID.fromString(String.valueOf(host)));
        } catch (Exception e) {
            log.debug("QR scan: listing {} not resolved: {}", id, e.getMessage());
            return Optional.empty();
        }
    }
}
