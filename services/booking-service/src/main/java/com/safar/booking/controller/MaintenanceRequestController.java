package com.safar.booking.controller;

import com.safar.booking.dto.*;
import com.safar.booking.entity.MaintenanceRequest;
import com.safar.booking.service.MaintenanceRequestService;
import com.safar.booking.service.TenancyAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/pg-tenancies/{tenancyId}/maintenance")
@RequiredArgsConstructor
public class MaintenanceRequestController {

    private final TenancyAccess access;
    private final MaintenanceRequestService maintenanceService;

    /** Caller is part of the tenancy, and the ticket belongs to that tenancy. */
    private TenancyAccess.Party requireRequest(Authentication auth, UUID tenancyId, UUID requestId) {
        TenancyAccess.Party party = access.participant(auth, tenancyId);
        if (!tenancyId.equals(maintenanceService.getRequest(requestId).getTenancyId())) {
            throw new java.util.NoSuchElementException("Ticket not found: " + requestId);
        }
        return party;
    }

    @PostMapping
    public ResponseEntity<MaintenanceRequest> createRequest(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @RequestBody CreateMaintenanceRequestDto request) {
        access.tenant(auth, tenancyId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(maintenanceService.createRequest(tenancyId, request));
    }

    @GetMapping
    public ResponseEntity<Page<MaintenanceRequest>> getRequests(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @RequestParam(required = false) String status,
            Pageable pageable) {
        access.participant(auth, tenancyId);
        return ResponseEntity.ok(maintenanceService.getRequests(tenancyId, status, pageable));
    }

    @GetMapping("/{requestId}")
    public ResponseEntity<TicketDetailResponse> getRequest(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @PathVariable UUID requestId) {
        requireRequest(auth, tenancyId, requestId);
        MaintenanceRequest request = maintenanceService.getRequest(requestId);
        return ResponseEntity.ok(maintenanceService.toDetailResponse(request));
    }

    @PutMapping("/{requestId}")
    public ResponseEntity<MaintenanceRequest> updateRequest(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @PathVariable UUID requestId,
            @RequestBody UpdateMaintenanceRequestDto request) {
        access.host(auth, tenancyId);
        requireRequest(auth, tenancyId, requestId);
        return ResponseEntity.ok(maintenanceService.updateRequest(requestId, request));
    }

    @PostMapping("/{requestId}/rate")
    public ResponseEntity<MaintenanceRequest> rateRequest(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @PathVariable UUID requestId,
            @RequestBody Map<String, Object> body) {
        access.tenant(auth, tenancyId);
        requireRequest(auth, tenancyId, requestId);
        int rating = ((Number) body.get("rating")).intValue();
        String feedback = (String) body.getOrDefault("feedback", "");
        return ResponseEntity.ok(maintenanceService.rateResolution(requestId, rating, feedback));
    }

    // ── New endpoints ──────────────────────────────────────────

    @PostMapping("/{requestId}/reopen")
    public ResponseEntity<TicketDetailResponse> reopenTicket(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @PathVariable UUID requestId,
            @RequestBody ReopenTicketRequest request) {
        access.tenant(auth, tenancyId);
        requireRequest(auth, tenancyId, requestId);
        MaintenanceRequest ticket = maintenanceService.reopenTicket(requestId, request.reason());
        return ResponseEntity.ok(maintenanceService.toDetailResponse(ticket));
    }

    @PostMapping("/{requestId}/close")
    public ResponseEntity<TicketDetailResponse> closeTicket(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @PathVariable UUID requestId) {
        requireRequest(auth, tenancyId, requestId);
        MaintenanceRequest ticket = maintenanceService.closeTicket(requestId);
        return ResponseEntity.ok(maintenanceService.toDetailResponse(ticket));
    }

    @PostMapping("/{requestId}/comments")
    public ResponseEntity<TicketCommentResponse> addComment(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @PathVariable UUID requestId,
            @RequestHeader("X-User-Id") UUID userId,
            @RequestBody TicketCommentDto comment) {
        TenancyAccess.Party party = requireRequest(auth, tenancyId, requestId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(maintenanceService.addComment(requestId, userId, party.name(), comment));
    }

    @GetMapping("/{requestId}/comments")
    public ResponseEntity<List<TicketCommentResponse>> getComments(
            Authentication auth,
            @PathVariable UUID tenancyId,
            @PathVariable UUID requestId) {
        requireRequest(auth, tenancyId, requestId);
        return ResponseEntity.ok(maintenanceService.getComments(requestId));
    }
}
