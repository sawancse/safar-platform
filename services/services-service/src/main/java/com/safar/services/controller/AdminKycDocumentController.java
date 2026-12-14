package com.safar.services.controller;

import com.safar.services.dto.KycDocumentResponse;
import com.safar.services.entity.enums.KycVerificationStatus;
import com.safar.services.service.KycDocumentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Admin review of individual vendor KYC documents (Aadhaar, PAN, FSSAI, face video…).
 *
 * The queue shows documents on listings the vendor has submitted, so a document
 * added or re-uploaded after approval (e.g. a face video recorded later, or a fix
 * after the team rejected a document) is visible here instead of going unnoticed.
 */
@RestController
@RequestMapping("/api/v1/services/admin/kyc-documents")
@RequiredArgsConstructor
public class AdminKycDocumentController {

    private final KycDocumentService kycService;

    private void requireAdmin(Authentication auth) {
        boolean isAdmin = auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!isAdmin) throw new AccessDeniedException("Admin access required");
    }

    private UUID userId(Authentication auth) {
        return UUID.fromString(auth.getName());
    }

    @GetMapping
    public ResponseEntity<List<KycDocumentService.AdminKycDocRow>> queue(
            Authentication auth,
            @RequestParam(defaultValue = "PENDING") KycVerificationStatus status) {
        requireAdmin(auth);
        return ResponseEntity.ok(kycService.adminQueue(status));
    }

    @PostMapping("/{id}/verify")
    public ResponseEntity<KycDocumentResponse> verify(@PathVariable UUID id, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(KycDocumentResponse.from(kycService.verify(id, userId(auth))));
    }

    /** Body: {"reason": "..."} — shown to the vendor, who can then upload a new one. */
    @PostMapping("/{id}/reject")
    public ResponseEntity<KycDocumentResponse> reject(@PathVariable UUID id,
                                                      @RequestBody Map<String, String> body,
                                                      Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(KycDocumentResponse.from(
                kycService.reject(id, userId(auth), body == null ? null : body.get("reason"))));
    }
}
