package com.safar.payment.controller;

import com.safar.payment.entity.HostPayout;
import com.safar.payment.service.HostPayoutService;
import com.safar.payment.service.TenancyGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/payments/host-payouts")
@RequiredArgsConstructor
public class HostPayoutController {

    private final HostPayoutService hostPayoutService;

    @GetMapping
    public ResponseEntity<Page<HostPayout>> getPayouts(
            Authentication auth,
            @RequestParam UUID hostId,
            Pageable pageable) {
        TenancyGuard.requireHostOrAdmin(auth, hostId);
        return ResponseEntity.ok(hostPayoutService.getPayouts(hostId, pageable));
    }

    @GetMapping("/summary")
    public ResponseEntity<Map<String, Object>> getPayoutSummary(
            Authentication auth,
            @RequestParam UUID hostId,
            @RequestParam int month,
            @RequestParam int year) {
        TenancyGuard.requireHostOrAdmin(auth, hostId);
        return ResponseEntity.ok(hostPayoutService.getPayoutSummary(hostId, month, year));
    }

    @PostMapping("/{id}/execute")
    public ResponseEntity<HostPayout> executeTransfer(Authentication auth, @PathVariable UUID id) {
        TenancyGuard.requireAdmin(auth);
        return ResponseEntity.ok(hostPayoutService.executeTransfer(id));
    }

    @PostMapping("/{id}/retry")
    public ResponseEntity<HostPayout> retryPayout(Authentication auth, @PathVariable UUID id) {
        TenancyGuard.requireAdmin(auth);
        return ResponseEntity.ok(hostPayoutService.retryPayout(id));
    }
}
