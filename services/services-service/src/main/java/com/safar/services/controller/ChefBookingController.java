package com.safar.services.controller;

import com.safar.services.dto.CreateChefBookingRequest;
import com.safar.services.dto.ModifyChefBookingRequest;
import com.safar.services.entity.ChefBooking;
import com.safar.services.service.ChefBookingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/chef-bookings")
@RequiredArgsConstructor
public class ChefBookingController {

    private final ChefBookingService chefBookingService;
    private final com.safar.services.privacy.ContactAccess contact;
    private final com.safar.services.service.EventBookingVendorService vendorJobs;

    private void requireAdmin(Authentication auth) {
        boolean isAdmin = auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!isAdmin) {
            throw new org.springframework.security.access.AccessDeniedException("Admin access required");
        }
    }

    // ── Admin ─────────────────────────────────────────────────

    @GetMapping("/admin/all")
    public ResponseEntity<Page<ChefBooking>> adminListAll(Pageable pageable, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(chefBookingService.adminListAll(pageable));
    }

    /** The cook's job on this booking. Its other actions are the shared ones under /chef-events/{id}/vendor/. */
    @GetMapping("/admin/{id}/vendor")
    public ResponseEntity<com.safar.services.dto.VendorAssignmentResponse> adminVendor(@PathVariable UUID id, Authentication auth) {
        requireAdmin(auth);
        var a = vendorJobs.activeForBooking(id);
        return a == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(a);
    }

    @PostMapping("/admin/{id}/assign")
    public ResponseEntity<ChefBooking> adminAssignChef(@PathVariable UUID id,
                                                        @RequestParam UUID chefId,
                                                        Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(chefBookingService.adminAssignChef(id, chefId));
    }

    @PostMapping("/admin/{id}/cancel")
    public ResponseEntity<ChefBooking> adminCancel(@PathVariable UUID id,
                                                    @RequestParam(required = false) String reason,
                                                    Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(chefBookingService.adminCancelBooking(id, reason));
    }

    /** @param part ADVANCE, or ALL for everything still due */
    public record CashPaymentRequest(String part, String note) {}

    /** Admin: the customer paid the advance, or everything still due, in cash. */
    @PostMapping("/admin/{id}/cash-payment")
    public ResponseEntity<ChefBooking> adminCashPayment(@PathVariable UUID id, @RequestBody CashPaymentRequest req,
                                                        Authentication auth) {
        requireAdmin(auth);
        if (req == null || !("ADVANCE".equals(req.part()) || "ALL".equals(req.part()))) {
            throw new IllegalArgumentException("part must be ADVANCE or ALL");
        }
        return ResponseEntity.ok(chefBookingService.recordCashPayment(
                UUID.fromString(auth.getName()), id, "ALL".equals(req.part()), req.note()));
    }

    @PostMapping("/admin/{id}/complete")
    public ResponseEntity<ChefBooking> adminComplete(@PathVariable UUID id, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(chefBookingService.adminCompleteBooking(id));
    }

    @PostMapping
    public ResponseEntity<ChefBooking> createBooking(Authentication auth,
                                                      @RequestBody CreateChefBookingRequest req) {
        UUID customerId = UUID.fromString(auth.getName());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(chefBookingService.createBooking(customerId, req));
    }

    @PostMapping("/{id}/confirm-payment")
    public ResponseEntity<ChefBooking> confirmPayment(Authentication auth,
                                                       @PathVariable UUID id,
                                                       @RequestParam String razorpayOrderId,
                                                       @RequestParam String razorpayPaymentId) {
        UUID customerId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(chefBookingService.confirmPayment(customerId, id, razorpayOrderId, razorpayPaymentId));
    }

    @PostMapping("/{id}/confirm")
    public ResponseEntity<ChefBooking> confirmBooking(Authentication auth,
                                                       @PathVariable UUID id) {
        UUID chefId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(contact.partnerView(chefBookingService.confirmBooking(chefId, id)));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<ChefBooking> cancelBooking(Authentication auth,
                                                      @PathVariable UUID id,
                                                      @RequestParam(required = false) String reason) {
        UUID userId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(contact.view(chefBookingService.cancelBooking(userId, id, reason), auth));
    }

    @PostMapping("/{id}/complete")
    public ResponseEntity<ChefBooking> completeBooking(Authentication auth,
                                                        @PathVariable UUID id) {
        UUID chefId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(contact.partnerView(chefBookingService.completeBooking(chefId, id)));
    }

    @PostMapping("/{id}/start-job")
    public ResponseEntity<ChefBooking> startJob(Authentication auth,
                                                 @PathVariable UUID id,
                                                 @RequestParam String otp) {
        UUID chefId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(contact.partnerView(chefBookingService.startJob(chefId, id, otp)));
    }

    @PostMapping("/{id}/pay-balance")
    public ResponseEntity<ChefBooking> payBalance(Authentication auth,
                                                   @PathVariable UUID id,
                                                   @RequestParam String razorpayOrderId,
                                                   @RequestParam String razorpayPaymentId) {
        UUID customerId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(chefBookingService.payBalance(customerId, id,
                razorpayOrderId, razorpayPaymentId));
    }

    @PostMapping("/{id}/rate")
    public ResponseEntity<ChefBooking> rateBooking(Authentication auth,
                                                    @PathVariable UUID id,
                                                    @RequestParam int rating,
                                                    @RequestParam(required = false) String comment,
                                                    @RequestBody(required = false) com.safar.services.dto.ReviewMediaRequest media) {
        UUID customerId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(chefBookingService.rateBooking(customerId, id, rating, comment, media));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ChefBooking> modifyBooking(Authentication auth,
                                                      @PathVariable UUID id,
                                                      @RequestBody ModifyChefBookingRequest req) {
        UUID customerId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(chefBookingService.modifyBooking(customerId, id, req));
    }

    @GetMapping("/my")
    public ResponseEntity<List<ChefBooking>> getMyBookings(Authentication auth) {
        UUID customerId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(chefBookingService.getMyBookings(customerId));
    }

    @GetMapping("/chef")
    public ResponseEntity<List<ChefBooking>> getChefBookings(Authentication auth) {
        UUID chefId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(chefBookingService.getChefBookings(chefId).stream().map(contact::partnerView).toList());
    }

    @PostMapping("/{id}/rebook")
    public ResponseEntity<ChefBooking> rebook(Authentication auth,
                                               @PathVariable UUID id,
                                               @RequestParam LocalDate newDate,
                                               @RequestParam(required = false) String newTime) {
        UUID customerId = UUID.fromString(auth.getName());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(chefBookingService.rebook(customerId, id, newDate, newTime));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ChefBooking> getBooking(@PathVariable UUID id, Authentication auth) {
        return ResponseEntity.ok(contact.view(contact.cookBooking(id), auth));
    }
}
