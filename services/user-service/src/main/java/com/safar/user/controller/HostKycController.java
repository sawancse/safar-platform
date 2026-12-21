package com.safar.user.controller;

import com.safar.user.dto.*;
import com.safar.user.service.HostKycService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/users/me/kyc")
@RequiredArgsConstructor
public class HostKycController {

    private final HostKycService kycService;

    @GetMapping
    public ResponseEntity<HostKycDto> getKyc(Authentication auth) {
        UUID userId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(kycService.getKyc(userId));
    }

    @PutMapping("/identity")
    public ResponseEntity<HostKycDto> updateIdentity(Authentication auth,
                                                      @Valid @RequestBody UpdateKycIdentityRequest req) {
        UUID userId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(kycService.updateIdentity(userId, req));
    }

    /** Sends (again) an OTP to the mobile linked to the saved Aadhaar. */
    @PostMapping("/aadhaar-otp")
    public ResponseEntity<HostKycDto> sendAadhaarOtp(Authentication auth) {
        UUID userId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(kycService.sendAadhaarOtp(userId));
    }

    @PostMapping("/aadhaar-otp/verify")
    public ResponseEntity<HostKycDto> verifyAadhaarOtp(Authentication auth,
                                                        @RequestBody java.util.Map<String, String> body) {
        UUID userId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(kycService.confirmAadhaarOtp(userId, body.get("otp")));
    }

    @PutMapping("/address")
    public ResponseEntity<HostKycDto> updateAddress(Authentication auth,
                                                     @Valid @RequestBody UpdateKycAddressRequest req) {
        UUID userId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(kycService.updateAddress(userId, req));
    }

    @PutMapping("/bank")
    public ResponseEntity<HostKycDto> updateBank(Authentication auth,
                                                  @Valid @RequestBody UpdateKycBankRequest req) {
        UUID userId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(kycService.updateBank(userId, req));
    }

    @PutMapping("/business")
    public ResponseEntity<HostKycDto> updateBusiness(Authentication auth,
                                                      @RequestBody UpdateKycBusinessRequest req) {
        UUID userId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(kycService.updateBusiness(userId, req));
    }

    @PutMapping("/documents")
    public ResponseEntity<HostKycDto> updateDocuments(Authentication auth,
                                                       @RequestBody java.util.Map<String, String> body) {
        UUID userId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(kycService.updateDocuments(userId,
                body.get("aadhaarFrontUrl"), body.get("aadhaarBackUrl"),
                body.get("panUrl"), body.get("selfieUrl"),
                body.get("faceVideoUrl"), body.get("faceVideoCode")));
    }

    @PostMapping("/submit")
    public ResponseEntity<HostKycDto> submit(Authentication auth) {
        UUID userId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(kycService.submit(userId));
    }

    // Admin endpoints
    @GetMapping("/admin/pending")
    public ResponseEntity<List<HostKycDto>> getPending() {
        return ResponseEntity.ok(kycService.getPendingKycs());
    }

    @PostMapping("/admin/{kycId}/approve")
    public ResponseEntity<HostKycDto> approve(@PathVariable UUID kycId, Authentication auth) {
        UUID adminId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(kycService.approve(kycId, adminId));
    }

    @PostMapping("/admin/{kycId}/reject")
    public ResponseEntity<HostKycDto> reject(@PathVariable UUID kycId,
                                              @RequestBody java.util.Map<String, String> body,
                                              Authentication auth) {
        UUID adminId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(kycService.reject(kycId, adminId, body.get("reason")));
    }
}
