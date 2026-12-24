package com.safar.booking.controller;

import com.safar.booking.dto.TicketCommentDto;
import com.safar.booking.dto.TicketCommentResponse;
import com.safar.booking.dto.TicketDetailResponse;
import com.safar.booking.dto.TicketStatsResponse;
import com.safar.booking.dto.UpdateMaintenanceRequestDto;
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

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/listings/{listingId}/tickets")
@RequiredArgsConstructor
public class HostTicketController {

    private final TenancyAccess access;
    private final MaintenanceRequestService maintenanceService;

    /** Caller hosts the listing, and the ticket belongs to that listing. */
    private void requireTicket(Authentication auth, UUID listingId, UUID requestId) {
        access.listingHost(auth, listingId);
        if (!listingId.equals(maintenanceService.getRequest(requestId).getListingId())) {
            throw new java.util.NoSuchElementException("Ticket not found: " + requestId);
        }
    }

    @GetMapping
    public ResponseEntity<Page<MaintenanceRequest>> getTickets(
            Authentication auth,
            @PathVariable UUID listingId,
            @RequestParam(required = false) String status,
            Pageable pageable) {
        access.listingHost(auth, listingId);
        return ResponseEntity.ok(maintenanceService.getTicketsByListing(listingId, status, pageable));
    }

    @GetMapping("/{requestId}")
    public ResponseEntity<TicketDetailResponse> getTicket(
            Authentication auth,
            @PathVariable UUID listingId,
            @PathVariable UUID requestId) {
        requireTicket(auth, listingId, requestId);
        MaintenanceRequest request = maintenanceService.getRequest(requestId);
        return ResponseEntity.ok(maintenanceService.toDetailResponse(request));
    }

    @PutMapping("/{requestId}")
    public ResponseEntity<MaintenanceRequest> updateTicket(
            Authentication auth,
            @PathVariable UUID listingId,
            @PathVariable UUID requestId,
            @RequestBody UpdateMaintenanceRequestDto request) {
        requireTicket(auth, listingId, requestId);
        return ResponseEntity.ok(maintenanceService.updateRequest(requestId, request));
    }

    @PostMapping("/{requestId}/comments")
    public ResponseEntity<TicketCommentResponse> addComment(
            Authentication auth,
            @PathVariable UUID listingId,
            @PathVariable UUID requestId,
            @RequestHeader("X-User-Id") UUID userId,
            @RequestBody TicketCommentDto comment) {
        requireTicket(auth, listingId, requestId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(maintenanceService.addComment(requestId, userId, "HOST", comment));
    }

    @GetMapping("/stats")
    public ResponseEntity<TicketStatsResponse> getStats(Authentication auth, @PathVariable UUID listingId) {
        access.listingHost(auth, listingId);
        return ResponseEntity.ok(maintenanceService.getTicketStats(listingId));
    }
}
