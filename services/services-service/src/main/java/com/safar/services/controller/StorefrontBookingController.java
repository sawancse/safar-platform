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
    public ResponseEntity<EventBookingVendor> accept(Authentication auth, @PathVariable UUID id) {
        return ResponseEntity.ok(storefrontBookingService.accept(userId(auth), id));
    }

    @PostMapping("/chef-events/{id}/vendor-decline")
    public ResponseEntity<EventBookingVendor> decline(Authentication auth, @PathVariable UUID id,
                                                      @RequestParam(required = false) String reason) {
        return ResponseEntity.ok(storefrontBookingService.decline(userId(auth), id, reason));
    }
}
