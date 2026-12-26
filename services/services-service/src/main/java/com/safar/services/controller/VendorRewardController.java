package com.safar.services.controller;

import com.safar.services.service.VendorRewardService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/** Vendor wallet (first-booking reward) and its admin page. */
@RestController
@RequestMapping("/api/v1/services")
@RequiredArgsConstructor
public class VendorRewardController {

    private final VendorRewardService rewards;

    public record ActiveRequest(boolean active) {}
    public record RejectRequest(String reason) {}

    private static UUID admin(Authentication auth) {
        boolean isAdmin = auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!isAdmin) throw new AccessDeniedException("Admin access required");
        return UUID.fromString(auth.getName());
    }

    /** Public (like any single listing): the current offer for the join pages; 204 when there is none. */
    @GetMapping("/listings/vendor-offer")
    public ResponseEntity<VendorRewardService.PublicOffer> offer() {
        return rewards.publicOffer().map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/listings/me/wallet")
    public VendorRewardService.VendorWallet wallet(Authentication auth) {
        return rewards.wallet(UUID.fromString(auth.getName()));
    }

    @GetMapping("/admin/vendor-rewards")
    public VendorRewardService.AdminView list(Authentication auth) {
        admin(auth);
        return rewards.admin();
    }

    /** What to add to this vendor's next payout. */
    @GetMapping("/admin/vendor-rewards/available/{vendorUserId}")
    public Map<String, Long> available(Authentication auth, @PathVariable UUID vendorUserId) {
        admin(auth);
        return Map.of("availablePaise", rewards.available(vendorUserId));
    }

    /** Dates, amounts and monthly limit. */
    @PutMapping("/admin/vendor-rewards/rule")
    public VendorRewardService.Rule save(Authentication auth, @RequestBody VendorRewardService.Settings req) {
        admin(auth);
        return rewards.save(req);
    }

    @PutMapping("/admin/vendor-rewards/active")
    public VendorRewardService.Rule active(Authentication auth, @RequestBody ActiveRequest req) {
        admin(auth);
        return rewards.setActive(req.active());
    }

    @PostMapping("/admin/vendor-rewards/{id}/approve")
    public void approve(Authentication auth, @PathVariable UUID id) {
        rewards.approve(id, admin(auth));
    }

    @PostMapping("/admin/vendor-rewards/{id}/reject")
    public void reject(Authentication auth, @PathVariable UUID id, @RequestBody RejectRequest req) {
        rewards.reject(id, req.reason(), admin(auth));
    }
}
