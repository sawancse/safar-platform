package com.safar.services.controller;

import com.safar.services.dto.StorefrontBookingRequest;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.service.StorefrontBookingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Vendor-managed (direct) bookings from a storefront.
 *
 *   POST /api/v1/services/listings/{id}/book          customer books this vendor's items (auth)
 *   GET  /api/v1/chef-events/vendor/assignments        vendor: assignment status per booking (auth)
 *   POST /api/v1/chef-events/{id}/vendor-accept        vendor accepts a direct booking (auth)
 *   POST /api/v1/chef-events/{id}/vendor-decline       vendor declines → released to platform pool (auth)
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class StorefrontBookingController {

    private final StorefrontBookingService storefrontBookingService;
    private final com.safar.services.service.DriverBookingService driverBookingService;
    private final com.safar.services.service.VenueBookingService venueBookingService;
    private final com.safar.services.privacy.ContactAccess contact;

    private static UUID userId(Authentication auth) {
        return UUID.fromString(auth.getName());
    }

    @PostMapping("/services/listings/{id}/book")
    public ResponseEntity<EventBooking> book(Authentication auth, @PathVariable UUID id,
                                             @RequestBody StorefrontBookingRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(storefrontBookingService.book(userId(auth), id, req));
    }

    @GetMapping("/chef-events/vendor/assignments")
    public ResponseEntity<List<Map<String, Object>>> myAssignments(Authentication auth) {
        return ResponseEntity.ok(storefrontBookingService.myAssignments(userId(auth)));
    }

    @PostMapping("/chef-events/{id}/vendor-accept")
    public ResponseEntity<EventBookingVendor> accept(Authentication auth, @PathVariable UUID id,
                                                     @RequestBody(required = false) java.util.Map<String, Object> body) {
        // Optional body for booking requests: {"totalPaise": 2500000, "note": "Includes travel to Lonavala"}
        // Carpentry / interiors may add {"startDate": "2026-12-20"}: when the work starts.
        Long total = null;
        String note = null;
        java.time.LocalDate startDate = null;
        if (body != null) {
            Object sd = body.get("startDate");
            if (sd != null && !sd.toString().isBlank()) startDate = parseDate(sd.toString(), "startDate");
            Object t = body.get("totalPaise");
            if (t instanceof Number n) total = n.longValue();
            else if (t instanceof String s && !s.isBlank()) {
                try { total = Long.parseLong(s.trim()); }
                catch (NumberFormatException e) { throw new IllegalArgumentException("totalPaise must be a whole number"); }
            }
            Object n = body.get("note");
            if (n != null) note = n.toString();
        }
        return ResponseEntity.ok(storefrontBookingService.accept(userId(auth), id, total, note, startDate));
    }

    /** Carpenter / interior designer fixes a site visit for a request: {"date","time","note"}. */
    @PostMapping("/chef-events/{id}/vendor-visit")
    public ResponseEntity<EventBooking> scheduleVisit(Authentication auth, @PathVariable UUID id,
                                                      @RequestBody java.util.Map<String, Object> body) {
        Object d = body == null ? null : body.get("date");
        java.time.LocalDate date = d == null || d.toString().isBlank() ? null : parseDate(d.toString(), "date");
        String time = body == null || body.get("time") == null ? null : body.get("time").toString();
        String note = body == null || body.get("note") == null ? null : body.get("note").toString();
        return ResponseEntity.ok(contact.partnerView(storefrontBookingService.scheduleVisit(userId(auth), id, date, time, note)));
    }

    private static java.time.LocalDate parseDate(String s, String field) {
        try {
            return java.time.LocalDate.parse(s.trim());
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException(field + " must be a date like 2026-12-20");
        }
    }

    /** Customer requests a trip from a driver partner, priced from the partner's rate card. */
    @PostMapping("/services/listings/{id}/driver-book")
    public ResponseEntity<EventBooking> driverBook(Authentication auth, @PathVariable UUID id,
                                                   @RequestBody com.safar.services.dto.DriverBookingRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(driverBookingService.book(userId(auth), id, req));
    }

    /** Customer asks a venue for a date + session, priced per plate from the venue's rate card. */
    @PostMapping("/services/listings/{id}/venue-book")
    public ResponseEntity<EventBooking> venueBook(Authentication auth, @PathVariable UUID id,
                                                  @RequestBody com.safar.services.dto.VenueBookingRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(venueBookingService.book(userId(auth), id, req));
    }

    /** Driver partner enters odometer readings (+ tolls / parking paid) → final bill. */
    @PostMapping("/chef-events/{id}/driver-settle")
    public ResponseEntity<EventBooking> driverSettle(Authentication auth, @PathVariable UUID id,
                                                     @RequestBody com.safar.services.service.DriverBookingService.Settlement body) {
        return ResponseEntity.ok(contact.partnerView(driverBookingService.settle(userId(auth), id, body)));
    }

    @PostMapping("/chef-events/{id}/vendor-decline")
    public ResponseEntity<EventBookingVendor> decline(Authentication auth, @PathVariable UUID id,
                                                      @RequestParam(required = false) String reason) {
        return ResponseEntity.ok(storefrontBookingService.decline(userId(auth), id, reason));
    }
}
