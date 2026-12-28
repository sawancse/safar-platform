package com.safar.services.controller;

import com.safar.services.entity.VendorBankAccount;
import com.safar.services.service.VendorBankService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Where a vendor is paid: bank account or UPI ID.
 *   Vendor: GET/PUT /api/v1/services/listings/me/bank-account  (masked number)
 *   Admin:  /api/v1/services/admin/bank-accounts/...            (full number, verify / reject)
 * Paths sit under existing gateway routes (/listings/**, /admin/**).
 */
@RestController
@RequiredArgsConstructor
public class VendorBankController {

    private final VendorBankService bankService;

    /** Vendor view — never returns the full account number or UPI ID. */
    public record VendorView(String accountHolderName, String accountNumberMasked, String ifsc, String bankName,
                             String branch, String proofUrl, String status, String rejectionReason,
                             OffsetDateTime updatedAt, String method, String upiIdMasked) {
        static VendorView of(VendorBankAccount a) {
            boolean upi = VendorBankAccount.UPI.equals(a.getMethod());
            String masked = VendorBankService.masked(a);
            return new VendorView(a.getAccountHolderName(), upi ? null : masked, a.getIfsc(), a.getBankName(),
                    a.getBranch(), a.getProofUrl(), a.getStatus(), a.getRejectionReason(), a.getUpdatedAt(),
                    a.getMethod(), upi ? masked : null);
        }
    }

    /** Admin view — full number so it can be checked against the cheque / passbook. */
    public record AdminView(UUID vendorUserId, String accountHolderName, String accountNumber, String ifsc,
                            String bankName, String branch, String proofUrl, String status, String rejectionReason,
                            UUID verifiedBy, OffsetDateTime verifiedAt, OffsetDateTime updatedAt,
                            String method, String upiId) {
        static AdminView of(VendorBankAccount a) {
            return new AdminView(a.getVendorUserId(), a.getAccountHolderName(), a.getAccountNumber(), a.getIfsc(),
                    a.getBankName(), a.getBranch(), a.getProofUrl(), a.getStatus(), a.getRejectionReason(),
                    a.getVerifiedBy(), a.getVerifiedAt(), a.getUpdatedAt(), a.getMethod(), a.getUpiId());
        }
    }

    public record RejectRequest(String reason) {}

    private static UUID userId(Authentication auth) {
        return UUID.fromString(auth.getName());
    }

    private static void requireAdmin(Authentication auth) {
        boolean isAdmin = auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!isAdmin) throw new AccessDeniedException("Admin access required");
    }

    // ── Vendor ──────────────────────────────────────────────

    @GetMapping("/api/v1/services/listings/me/bank-account")
    public ResponseEntity<VendorView> mine(Authentication auth) {
        return bankService.forVendor(userId(auth))
                .map(a -> ResponseEntity.ok(VendorView.of(a)))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PutMapping("/api/v1/services/listings/me/bank-account")
    public ResponseEntity<VendorView> save(@RequestBody VendorBankService.SaveRequest body, Authentication auth) {
        return ResponseEntity.ok(VendorView.of(bankService.save(userId(auth), body)));
    }

    // ── Admin ───────────────────────────────────────────────

    @GetMapping("/api/v1/services/admin/bank-accounts")
    public ResponseEntity<List<AdminView>> queue(@RequestParam(defaultValue = "PENDING") String status,
                                                 Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(bankService.listByStatus(status).stream().map(AdminView::of).toList());
    }

    @GetMapping("/api/v1/services/admin/bank-accounts/{vendorUserId}")
    public ResponseEntity<AdminView> forVendor(@PathVariable UUID vendorUserId, Authentication auth) {
        requireAdmin(auth);
        return bankService.forVendor(vendorUserId)
                .map(a -> ResponseEntity.ok(AdminView.of(a)))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/api/v1/services/admin/bank-accounts/{vendorUserId}/verify")
    public ResponseEntity<AdminView> verify(@PathVariable UUID vendorUserId, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(AdminView.of(bankService.verify(vendorUserId, userId(auth))));
    }

    @PostMapping("/api/v1/services/admin/bank-accounts/{vendorUserId}/reject")
    public ResponseEntity<AdminView> reject(@PathVariable UUID vendorUserId, @RequestBody RejectRequest body,
                                            Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(AdminView.of(bankService.reject(vendorUserId, userId(auth),
                body == null ? null : body.reason())));
    }
}
