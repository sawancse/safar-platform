package com.safar.booking.controller;

import com.safar.booking.dto.BookingResponse;
import com.safar.booking.entity.Booking;
import com.safar.booking.entity.enums.BookingStatus;
import com.safar.booking.repository.BookingRepository;
import com.safar.booking.repository.PgTenancyRepository;
import com.safar.booking.service.BookingService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
public class AdminBookingController {

    private final BookingService bookingService;
    private final com.safar.booking.service.StayRefundService stayRefundService;
    private final BookingRepository bookingRepository;
    private final PgTenancyRepository pgTenancyRepository;
    private final KafkaTemplate<String, String> kafka;
    private final RestTemplate restTemplate;

    @Value("${services.chef-service.url}")
    private String chefServiceUrl;

    // ── All bookings (paginated, filterable) ─────────────────────────────────

    @GetMapping("/bookings")
    public ResponseEntity<Page<BookingResponse>> getAllBookings(
            Authentication auth,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) UUID hostId,
            @RequestParam(required = false) UUID guestId,
            @RequestParam(required = false) UUID listingId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        requireAdmin(auth);
        return ResponseEntity.ok(bookingService.searchAllBookings(
                status, hostId, guestId, listingId, dateFrom, dateTo, search, sortBy, sortDir, page, size));
    }

    // ── Single booking detail ────────────────────────────────────────────────

    @GetMapping("/bookings/{id}")
    public ResponseEntity<BookingResponse> getBooking(Authentication auth, @PathVariable UUID id) {
        requireAdmin(auth);
        return ResponseEntity.ok(bookingService.getBooking(id));
    }

    // ── Bookings by host ─────────────────────────────────────────────────────

    @GetMapping("/bookings/by-host/{hostId}")
    public ResponseEntity<List<BookingResponse>> getBookingsByHost(Authentication auth, @PathVariable UUID hostId) {
        requireAdmin(auth);
        return ResponseEntity.ok(bookingService.getBookingsByHostForAdmin(hostId));
    }

    // ── Bookings by guest ────────────────────────────────────────────────────

    @GetMapping("/bookings/by-guest/{guestId}")
    public ResponseEntity<List<BookingResponse>> getBookingsByGuest(Authentication auth, @PathVariable UUID guestId) {
        requireAdmin(auth);
        return ResponseEntity.ok(bookingService.getBookingsByGuestForAdmin(guestId));
    }

    // ── Admin cancel ─────────────────────────────────────────────────────────

    /** Refunds of cancelled stays. */
    @GetMapping("/bookings/cancel-refunds")
    public ResponseEntity<java.util.List<java.util.Map<String, Object>>> cancelRefunds(Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(stayRefundService.adminList());
    }

    /** Resend a failed refund of a cancelled stay. */
    @PostMapping("/bookings/{id}/cancel-refund-retry")
    public ResponseEntity<com.safar.booking.entity.BookingRefund> retryCancelRefund(@PathVariable UUID id, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(stayRefundService.adminRetry(id));
    }

    @PostMapping("/bookings/{id}/cancel")
    public ResponseEntity<BookingResponse> adminCancel(
            Authentication auth,
            @PathVariable UUID id,
            @RequestParam(required = false) String reason) {
        requireAdmin(auth);
        return ResponseEntity.ok(bookingService.adminCancelBooking(id, reason));
    }

    // ── Confirm cash/COD booking (mark as payment collected at property) ────

    @PostMapping("/bookings/{id}/confirm-cash")
    public ResponseEntity<BookingResponse> adminConfirmCash(
            Authentication auth,
            @PathVariable UUID id) {
        requireAdmin(auth);
        return ResponseEntity.ok(bookingService.adminConfirmCashBooking(id));
    }

    @PostMapping("/bookings/{id}/record-cash-payment")
    public ResponseEntity<BookingResponse> adminRecordCashPayment(
            Authentication auth,
            @PathVariable UUID id,
            @RequestParam long amountPaise,
            @RequestParam(required = false) String note) {
        requireAdmin(auth);
        return ResponseEntity.ok(bookingService.adminRecordCashPayment(id, amountPaise, note));
    }

    // ── Admin deposit refund ──────────────────────────────────────────────────

    @PostMapping("/bookings/{id}/deposit-refund")
    public ResponseEntity<BookingResponse> adminDepositRefund(
            Authentication auth,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "FULL") String refundType,
            @RequestParam(required = false) Long deductionPaise,
            @RequestParam(required = false) String deductionReason) {
        requireAdmin(auth);
        return ResponseEntity.ok(bookingService.adminRefundDeposit(id, refundType, deductionPaise, deductionReason));
    }

    // ── Bookings with pending deposits ──────────────────────────────────────

    @GetMapping("/bookings/pending-deposits")
    public ResponseEntity<Page<BookingResponse>> getPendingDeposits(
            Authentication auth,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        requireAdmin(auth);
        return ResponseEntity.ok(bookingService.getBookingsWithPendingDeposits(page, size));
    }

    // ── Stats for dashboard ──────────────────────────────────────────────────

    @GetMapping("/bookings/stats")
    public ResponseEntity<Map<String, Object>> getStats(
            Authentication auth,
            @RequestParam(defaultValue = "30") int days) {
        requireAdmin(auth);

        List<Booking> all = bookingRepository.findAll();

        // Counts by status
        Map<String, Long> byStatus = all.stream()
                .collect(Collectors.groupingBy(b -> b.getStatus().name(), Collectors.counting()));

        // Daily trend for last N days
        java.time.OffsetDateTime cutoff = LocalDate.now().minusDays(days).atStartOfDay()
                .atOffset(java.time.ZoneOffset.UTC);
        List<Map<String, Object>> trend = all.stream()
                .filter(b -> b.getCreatedAt() != null && b.getCreatedAt().isAfter(cutoff))
                .collect(Collectors.groupingBy(b -> b.getCreatedAt().toLocalDate().toString()))
                .entrySet().stream()
                .map(e -> {
                    Map<String, Object> day = new LinkedHashMap<>();
                    day.put("date", e.getKey());
                    day.put("count", e.getValue().size());
                    day.put("revenuePaise", e.getValue().stream()
                            .mapToLong(b -> b.getTotalAmountPaise() != null ? b.getTotalAmountPaise() : 0).sum());
                    return day;
                })
                .sorted(Comparator.comparing(m -> (String) m.get("date")))
                .toList();

        // Total revenue
        long totalRevenue = all.stream()
                .mapToLong(b -> b.getTotalAmountPaise() != null ? b.getTotalAmountPaise() : 0).sum();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", all.size());
        result.put("byStatus", byStatus);
        result.put("totalRevenuePaise", totalRevenue);
        result.put("trend", trend);

        return ResponseEntity.ok(result);
    }

    // ── Unique guests ────────────────────────────────────────────────────────

    @GetMapping("/guests")
    public ResponseEntity<List<Map<String, Object>>> getGuests(Authentication auth) {
        requireAdmin(auth);

        List<Booking> all = bookingRepository.findAll();

        // Dedupe by identity: same phone (normalized) → same person across multiple auth accounts;
        // fall back to email, then guestId. Collapses duplicates created by phone+email+Google logins.
        Map<String, List<Booking>> byIdentity = all.stream()
                .collect(Collectors.groupingBy(AdminBookingController::identityKey));

        List<Map<String, Object>> guests = byIdentity.values().stream().map(bookings -> {
            Booking latest = bookings.stream()
                    .max(Comparator.comparing(b -> b.getCreatedAt() != null ? b.getCreatedAt() : java.time.OffsetDateTime.MIN))
                    .orElse(bookings.get(0));

            // Collect all distinct guestIds merged under this identity (for admin drill-down)
            List<UUID> mergedGuestIds = bookings.stream()
                    .map(Booking::getGuestId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();

            Map<String, Object> guest = new LinkedHashMap<>();
            guest.put("guestId", latest.getGuestId());
            guest.put("mergedGuestIds", mergedGuestIds);
            guest.put("name", (latest.getGuestFirstName() != null ? latest.getGuestFirstName() : "") + " "
                    + (latest.getGuestLastName() != null ? latest.getGuestLastName() : ""));
            guest.put("email", latest.getGuestEmail());
            guest.put("phone", latest.getGuestPhone());
            guest.put("totalBookings", bookings.size());
            guest.put("totalSpendPaise", bookings.stream()
                    .mapToLong(b -> b.getTotalAmountPaise() != null ? b.getTotalAmountPaise() : 0).sum());
            guest.put("lastBookingDate", latest.getCreatedAt() != null ? latest.getCreatedAt().toString() : null);
            return guest;
        }).sorted((a, b) -> Integer.compare((int) b.get("totalBookings"), (int) a.get("totalBookings")))
                .toList();

        return ResponseEntity.ok(guests);
    }

    private static String identityKey(Booking b) {
        String phone = normalizePhone(b.getGuestPhone());
        if (phone != null) return "p:" + phone;
        String email = b.getGuestEmail();
        if (email != null && !email.isBlank()) return "e:" + email.trim().toLowerCase();
        return "u:" + (b.getGuestId() != null ? b.getGuestId().toString() : "unknown");
    }

    private static String normalizePhone(String raw) {
        if (raw == null) return null;
        String digits = raw.replaceAll("\\D+", "");
        if (digits.length() < 10) return null;
        // Strip leading country code / zero so "+917367034296" and "7367034296" collapse
        return digits.substring(digits.length() - 10);
    }

    // ── Merge duplicate guest accounts ───────────────────────────────────────

    /**
     * Repoint bookings and PG tenancies from loserId to keeperId, then publish
     * a user.merged Kafka event so every other service can repoint its own FKs
     * (chef_profiles, user_profiles, listings, reviews, donations, etc.).
     * The actual auth.users row deletion happens in auth-service on the event.
     */
    @PostMapping("/guests/merge")
    @Transactional
    public ResponseEntity<Map<String, Object>> mergeGuests(
            Authentication auth,
            @RequestBody Map<String, String> body) {
        requireAdmin(auth);

        UUID keeperId = UUID.fromString(body.get("keeperId"));
        UUID loserId = UUID.fromString(body.get("loserId"));
        if (keeperId.equals(loserId)) {
            throw new IllegalArgumentException("keeperId and loserId must differ");
        }

        int bookingsMoved = 0;
        for (Booking b : bookingRepository.findByGuestId(loserId)) {
            b.setGuestId(keeperId);
            bookingRepository.save(b);
            bookingsMoved++;
        }

        int tenanciesMoved = 0;
        for (var t : pgTenancyRepository.findByTenantId(loserId,
                org.springframework.data.domain.Pageable.unpaged())) {
            t.setTenantId(keeperId);
            pgTenancyRepository.save(t);
            tenanciesMoved++;
        }

        // Synchronously repoint chef_profiles.user_id in chef-service.
        int chefProfilesMoved = 0;
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> resp = restTemplate.postForObject(
                    chefServiceUrl + "/api/v1/internal/chefs/merge",
                    Map.of("keeperId", keeperId.toString(), "loserId", loserId.toString()),
                    Map.class);
            if (resp != null && resp.get("chefProfilesMoved") instanceof Number n) {
                chefProfilesMoved = n.intValue();
            }
        } catch (Exception e) {
            // Non-fatal — don't roll back bookings merge if chef-service is unreachable.
        }

        // Kafka broadcast for any other services that want to subscribe later
        // (user-service, listing-service, review-service, payment-service).
        try {
            String event = String.format(
                    "{\"keeperId\":\"%s\",\"loserId\":\"%s\",\"mergedBy\":\"%s\"}",
                    keeperId, loserId, auth.getName());
            kafka.send("user.merged", keeperId.toString(), event);
        } catch (Exception e) {
            // Non-fatal.
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("keeperId", keeperId);
        result.put("loserId", loserId);
        result.put("bookingsMoved", bookingsMoved);
        result.put("tenanciesMoved", tenanciesMoved);
        result.put("chefProfilesMoved", chefProfilesMoved);
        return ResponseEntity.ok(result);
    }

    private void requireAdmin(Authentication auth) {
        boolean isAdmin = auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!isAdmin) {
            throw new AccessDeniedException("Admin access required");
        }
    }
}
