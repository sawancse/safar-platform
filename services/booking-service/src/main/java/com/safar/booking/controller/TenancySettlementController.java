package com.safar.booking.controller;

import com.safar.booking.dto.*;
import com.safar.booking.entity.SettlementDeduction;
import com.safar.booking.entity.TenancySettlement;
import com.safar.booking.service.TenancySettlementService;
import com.safar.booking.service.TenancyAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/pg-tenancies/{tenancyId}/settlement")
@RequiredArgsConstructor
public class TenancySettlementController {

    private final TenancyAccess access;
    private final TenancySettlementService settlementService;

    @PostMapping
    public ResponseEntity<SettlementResponse> initiateSettlement(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @RequestBody InitiateSettlementRequest request) {
        access.host(auth, tenancyId);
        TenancySettlement settlement = settlementService.initiateSettlement(tenancyId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(settlementService.toResponse(settlement));
    }

    @GetMapping
    public ResponseEntity<SettlementResponse> getSettlement(Authentication auth, @PathVariable UUID tenancyId) {
        access.participant(auth, tenancyId);
        TenancySettlement settlement = settlementService.getByTenancyId(tenancyId);
        return ResponseEntity.ok(settlementService.toResponse(settlement));
    }

    @PostMapping("/deductions")
    public ResponseEntity<Map<String, Object>> addDeduction(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @RequestBody AddDeductionRequest request) {
        access.host(auth, tenancyId);
        SettlementDeduction deduction = settlementService.addDeduction(tenancyId, request);
        TenancySettlement updated = settlementService.getByTenancyId(tenancyId);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "deductionId", deduction.getId(),
                "settlement", settlementService.toResponse(updated)
        ));
    }

    @DeleteMapping("/deductions/{deductionId}")
    public ResponseEntity<SettlementResponse> removeDeduction(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @PathVariable UUID deductionId) {
        access.host(auth, tenancyId);
        settlementService.removeDeduction(tenancyId, deductionId);
        TenancySettlement updated = settlementService.getByTenancyId(tenancyId);
        return ResponseEntity.ok(settlementService.toResponse(updated));
    }

    @PostMapping("/inspection")
    public ResponseEntity<SettlementResponse> completeInspection(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @RequestBody Map<String, String> body) {
        access.host(auth, tenancyId);
        String notes = body.getOrDefault("inspectionNotes", "");
        TenancySettlement settlement = settlementService.completeInspection(tenancyId, notes);
        return ResponseEntity.ok(settlementService.toResponse(settlement));
    }

    @PostMapping("/approve")
    public ResponseEntity<SettlementResponse> approveSettlement(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @RequestHeader(value = "X-User-Role", defaultValue = "TENANT") String role) {
        TenancyAccess.Party party = access.participant(auth, tenancyId);
        // the header is only believed from an admin approving for one side
        TenancySettlement settlement = settlementService.approveSettlement(
                tenancyId, party == TenancyAccess.Party.ADMIN ? role : party.name());
        return ResponseEntity.ok(settlementService.toResponse(settlement));
    }

    @PostMapping("/process-refund")
    public ResponseEntity<SettlementResponse> processRefund(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @RequestParam(required = false) String upiId) {
        UUID hostId = access.host(auth, tenancyId);
        TenancySettlement settlement = settlementService.processRefund(tenancyId, hostId, upiId);
        return ResponseEntity.ok(settlementService.toResponse(settlement));
    }

    @PostMapping("/mark-settled")
    public ResponseEntity<SettlementResponse> markSettled(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @RequestParam(required = false) String razorpayRefundId) {
        access.host(auth, tenancyId);
        TenancySettlement settlement = settlementService.markSettled(tenancyId, razorpayRefundId);
        return ResponseEntity.ok(settlementService.toResponse(settlement));
    }

    // ── Inspection Checklist ──────────────────────────────────

    @PostMapping("/checklist")
    public ResponseEntity<InspectionChecklistItemResponse> addChecklistItem(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @RequestBody InspectionChecklistItemDto item) {
        access.host(auth, tenancyId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(settlementService.addChecklistItem(tenancyId, item));
    }

    @GetMapping("/checklist")
    public ResponseEntity<List<InspectionChecklistItemResponse>> getChecklist(
            Authentication auth,
            @PathVariable UUID tenancyId) {
        access.participant(auth, tenancyId);
        return ResponseEntity.ok(settlementService.getChecklistItems(tenancyId));
    }

    @DeleteMapping("/checklist/{itemId}")
    public ResponseEntity<Void> removeChecklistItem(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @PathVariable UUID itemId) {
        access.host(auth, tenancyId);
        settlementService.removeChecklistItem(tenancyId, itemId);
        return ResponseEntity.noContent().build();
    }

    // ── Dispute ──────────────────────────────────────────────

    @PostMapping("/deductions/{deductionId}/dispute")
    public ResponseEntity<Void> disputeDeduction(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @PathVariable UUID deductionId,
            @RequestBody DisputeDeductionRequest request) {
        access.tenant(auth, tenancyId);
        settlementService.disputeDeduction(tenancyId, deductionId, request.reason());
        return ResponseEntity.ok().build();
    }

    @PostMapping("/dispute")
    public ResponseEntity<Void> disputeSettlement(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @RequestBody DisputeDeductionRequest request) {
        access.tenant(auth, tenancyId);
        settlementService.disputeSettlement(tenancyId, request.reason());
        return ResponseEntity.ok().build();
    }

    // ── Bank Details ──────────────────────────────────────────

    @PostMapping("/bank-details")
    public ResponseEntity<Void> saveBankDetails(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @RequestBody TenantBankDetailsRequest request) {
        access.tenant(auth, tenancyId);
        settlementService.saveBankDetails(tenancyId, request);
        return ResponseEntity.ok().build();
    }

    // ── Timeline ──────────────────────────────────────────────

    @GetMapping("/timeline")
    public ResponseEntity<List<SettlementTimelineResponse>> getTimeline(
            Authentication auth,
            @PathVariable UUID tenancyId) {
        access.participant(auth, tenancyId);
        return ResponseEntity.ok(settlementService.getTimeline(tenancyId));
    }
}
