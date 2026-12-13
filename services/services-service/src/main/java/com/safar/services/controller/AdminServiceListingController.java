package com.safar.services.controller;

import com.safar.services.dto.RejectListingRequest;
import com.safar.services.dto.ServiceListingResponse;
import com.safar.services.entity.enums.ServiceListingStatus;
import com.safar.services.service.ServiceListingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Admin queue for service-listing approvals. The admin only ever clicks
 * Approve / Reject — never types vendor data.
 */
@RestController
@RequestMapping("/api/v1/services/admin/listings")
@RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class AdminServiceListingController {

    private final ServiceListingService listingService;
    private final com.safar.services.service.VendorInviteService inviteService;

    private void requireAdmin(Authentication auth) {
        boolean isAdmin = auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!isAdmin) throw new AccessDeniedException("Admin access required");
    }

    /** Approve, then stamp the vendor's invite (if they came from one) as completed. */
    private com.safar.services.entity.ServiceListing approveAndTrack(UUID id, UUID adminId) {
        var approved = listingService.approve(id, adminId);
        try {
            inviteService.markCompleted(id);
        } catch (RuntimeException e) {
            log.warn("Couldn't mark invite completed for listing {}: {}", id, e.getMessage());
        }
        return approved;
    }

    private UUID userId(Authentication auth) {
        return UUID.fromString(auth.getName());
    }

    @GetMapping
    public ResponseEntity<List<ServiceListingResponse>> queue(
            Authentication auth,
            @RequestParam(defaultValue = "PENDING_REVIEW") ServiceListingStatus status) {
        requireAdmin(auth);
        return ResponseEntity.ok(listingService.listByStatus(status).stream()
                .map(ServiceListingResponse::from).toList());
    }

    @GetMapping("/{id}")
    public ResponseEntity<ServiceListingResponse> get(@PathVariable UUID id, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(ServiceListingResponse.from(listingService.get(id)));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<ServiceListingResponse> approve(@PathVariable UUID id, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(ServiceListingResponse.from(
                approveAndTrack(id, userId(auth))));
    }

    @PostMapping("/{id}/reject")
    public ResponseEntity<ServiceListingResponse> reject(@PathVariable UUID id,
                                                         @RequestBody RejectListingRequest body,
                                                         Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(ServiceListingResponse.from(
                listingService.reject(id, userId(auth), body.reason())));
    }

    @PostMapping("/{id}/suspend")
    public ResponseEntity<ServiceListingResponse> suspend(@PathVariable UUID id,
                                                          @RequestBody RejectListingRequest body,
                                                          Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(ServiceListingResponse.from(
                listingService.suspend(id, userId(auth), body.reason())));
    }

    @PostMapping("/{id}/restore")
    public ResponseEntity<ServiceListingResponse> restore(@PathVariable UUID id, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(ServiceListingResponse.from(
                listingService.restore(id, userId(auth))));
    }

    /**
     * Per-vendor commission override (negotiated deal — e.g. high-volume vendor
     * gets a flat 8% regardless of tier, or a strategic vendor gets 0% for the
     * launch period). Pass {@code commissionPctOverride: null} to clear and
     * fall back to the rate-config table.
     */
    public record CommissionOverrideRequest(
            java.math.BigDecimal commissionPctOverride,
            String commissionOverrideReason) {}

    // ── Pending changes (post-VERIFIED re-review) ────────────────

    @GetMapping("/pending-changes")
    public ResponseEntity<List<ServiceListingResponse>> queuePendingChanges(Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(listingService.listWithPendingChanges().stream()
                .map(ServiceListingResponse::from).toList());
    }

    @PostMapping("/{id}/approve-changes")
    public ResponseEntity<ServiceListingResponse> approveChanges(@PathVariable UUID id, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(ServiceListingResponse.from(
                listingService.approvePendingChanges(id, userId(auth))));
    }

    @PostMapping("/{id}/reject-changes")
    public ResponseEntity<ServiceListingResponse> rejectChanges(@PathVariable UUID id, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(ServiceListingResponse.from(
                listingService.rejectPendingChanges(id, userId(auth))));
    }

    @PutMapping("/{id}/commission-override")
    public ResponseEntity<ServiceListingResponse> setCommissionOverride(
            @PathVariable UUID id,
            @RequestBody CommissionOverrideRequest body,
            Authentication auth) {
        requireAdmin(auth);
        var listing = listingService.get(id);
        if (body.commissionPctOverride() != null) {
            if (body.commissionPctOverride().signum() < 0
                    || body.commissionPctOverride().compareTo(new java.math.BigDecimal("50")) > 0) {
                throw new IllegalArgumentException("commissionPctOverride must be in [0, 50]");
            }
        }
        listing.setCommissionPctOverride(body.commissionPctOverride());
        listing.setCommissionOverrideReason(body.commissionOverrideReason());
        // Bypass the lifecycle service — admin override is a metadata edit
        return ResponseEntity.ok(ServiceListingResponse.from(
                listingService.adminSaveListing(listing)));
    }
}
