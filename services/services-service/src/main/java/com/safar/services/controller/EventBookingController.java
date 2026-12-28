package com.safar.services.controller;

import com.safar.services.dto.AssignStaffRequest;
import com.safar.services.dto.AssignVendorRequest;
import com.safar.services.dto.CreateEventBookingRequest;
import com.safar.services.dto.MarkVendorPayoutRequest;
import com.safar.services.dto.ModifyEventBookingRequest;
import com.safar.services.dto.ReviewMediaRequest;
import com.safar.services.dto.VendorAssignmentResponse;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingStaff;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.privacy.ContactAccess;
import com.safar.services.repository.ChefProfileRepository;
import com.safar.services.repository.EventBookingStaffRepository;
import com.safar.services.service.EventBookingService;
import com.safar.services.service.EventBookingStaffService;
import com.safar.services.service.EventBookingVendorService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/chef-events")
@RequiredArgsConstructor
public class EventBookingController {

    private final EventBookingService eventBookingService;
    private final com.safar.services.service.DriverBookingService driverBookingService;
    private final com.safar.services.service.DepositService depositService;
    private final com.safar.services.service.CancellationRefundService cancellationRefundService;
    private final EventBookingStaffService eventBookingStaffService;
    private final EventBookingVendorService eventBookingVendorService;
    private final com.safar.services.service.VendorJobLinkService vendorJobLinkService;
    private final ChefProfileRepository chefProfileRepo;
    private final EventBookingStaffRepository eventBookingStaffRepo;
    private final ContactAccess contact;

    /** Every customer's booking, with names, phones and addresses: admins only. */
    @GetMapping
    public ResponseEntity<Page<EventBooking>> browse(Pageable pageable, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(eventBookingService.browseEvents(pageable));
    }

    /**
     * Aggregate ratings across all chefs and by staff role. Powers the star
     * badges on /cooks/services flagship cards. Public endpoint — safe data,
     * just averages and counts. Falls back to zero rather than throwing if
     * there's no data yet.
     */
    @GetMapping("/aggregate-ratings")
    public ResponseEntity<Map<String, Map<String, Object>>> aggregateRatings() {
        Map<String, Map<String, Object>> out = new java.util.LinkedHashMap<>();

        // Chef rating from ChefProfile.rating
        Object[] chef = chefProfileRepo.aggregateChefRating();
        out.put("chef", ratingEntry(chef != null && chef.length > 0 ? chef[0] : null,
                                     chef != null && chef.length > 1 ? chef[1] : null));

        // Each staff role from event_booking_staff
        for (Object[] row : eventBookingStaffRepo.aggregateRatingsByRole()) {
            if (row == null || row.length < 3) continue;
            String role = (String) row[0];
            out.put(role, ratingEntry(row[1], row[2]));
        }
        return ResponseEntity.ok(out);
    }

    private static Map<String, Object> ratingEntry(Object avg, Object count) {
        Map<String, Object> m = new java.util.HashMap<>();
        double avgD = avg instanceof Number ? ((Number) avg).doubleValue() : 0.0;
        long countL = count instanceof Number ? ((Number) count).longValue() : 0L;
        m.put("avg",   Math.round(avgD * 10.0) / 10.0);   // 1 decimal
        m.put("count", countL);
        return m;
    }

    private void requireAdmin(Authentication auth) {
        boolean isAdmin = auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!isAdmin) {
            throw new org.springframework.security.access.AccessDeniedException("Admin access required");
        }
    }

    // ── Admin ─────────────────────────────────────────────────

    @GetMapping("/admin/all")
    public ResponseEntity<Page<EventBooking>> adminListAll(Pageable pageable, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(eventBookingService.browseEvents(pageable));
    }

    @PostMapping("/admin/{id}/assign")
    public ResponseEntity<EventBooking> adminAssignChef(@PathVariable UUID id,
                                                         @RequestParam UUID chefId,
                                                         Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(eventBookingService.adminAssignChef(id, chefId));
    }

    /** Admin: retry a driver-trip settlement refund that failed (or got no answer). */
    @PostMapping("/admin/{id}/driver-refund-retry")
    public ResponseEntity<EventBooking> adminRetryDriverRefund(@PathVariable UUID id, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(driverBookingService.retryRefund(id));
    }

    public record DepositAdjustRequest(Long refundPaise, String note) {}

    /** Admin: give back part of the deposit the vendor kept (e.g. after a customer dispute). */
    @PostMapping("/admin/{id}/deposit-adjust")
    public ResponseEntity<EventBooking> adminDepositAdjust(@PathVariable UUID id, @RequestBody DepositAdjustRequest req,
                                                           Authentication auth) {
        requireAdmin(auth);
        if (req == null || req.refundPaise() == null) throw new IllegalArgumentException("refundPaise is required");
        return ResponseEntity.ok(depositService.adminAdjust(id, req.refundPaise(), req.note()));
    }

    /** Admin: resend a failed deposit refund. */
    @PostMapping("/admin/{id}/deposit-retry")
    public ResponseEntity<EventBooking> adminDepositRetry(@PathVariable UUID id, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(depositService.adminRetry(id));
    }

    /** Admin: refunds of cancelled bookings. */
    @GetMapping("/admin/cancel-refunds")
    public ResponseEntity<java.util.List<java.util.Map<String, Object>>> adminCancelRefunds(Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(cancellationRefundService.adminList());
    }

    /** Admin: resend a failed refund of a cancelled booking. */
    @PostMapping("/admin/{id}/cancel-refund-retry")
    public ResponseEntity<java.util.List<com.safar.services.entity.CancellationRefund>> adminCancelRefundRetry(
            @PathVariable UUID id, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(cancellationRefundService.adminRetry(id));
    }

    @PostMapping("/admin/{id}/cancel")
    public ResponseEntity<EventBooking> adminCancel(@PathVariable UUID id,
                                                     @RequestParam(required = false) String reason,
                                                     Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(eventBookingService.adminCancelEvent(id, reason));
    }

    /** @param part ADVANCE, or ALL for everything still due */
    public record CashPaymentRequest(String part, String note) {}

    /** Admin: the customer paid the advance, or everything still due, in cash. */
    @PostMapping("/admin/{id}/cash-payment")
    public ResponseEntity<EventBooking> adminCashPayment(@PathVariable UUID id, @RequestBody CashPaymentRequest req,
                                                         Authentication auth) {
        requireAdmin(auth);
        if (req == null || !("ADVANCE".equals(req.part()) || "ALL".equals(req.part()))) {
            throw new IllegalArgumentException("part must be ADVANCE or ALL");
        }
        return ResponseEntity.ok(eventBookingService.recordCashPayment(
                UUID.fromString(auth.getName()), id, "ALL".equals(req.part()), req.note()));
    }

    @PostMapping("/admin/{id}/complete")
    public ResponseEntity<EventBooking> adminComplete(@PathVariable UUID id, Authentication auth) {
        requireAdmin(auth);
        return ResponseEntity.ok(eventBookingService.adminCompleteEvent(id));
    }

    @PostMapping
    public ResponseEntity<EventBooking> createEvent(Authentication auth,
                                                     @RequestBody CreateEventBookingRequest req) {
        UUID customerId = auth != null ? UUID.fromString(auth.getName()) : null;
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(eventBookingService.createEventBooking(customerId, req));
    }

    // ── Staff assignment (chef assigns team members to a booking) ──────
    @GetMapping("/{id}/staff")
    public ResponseEntity<List<com.safar.services.dto.EventStaffAssignmentResponse>> listStaff(@PathVariable UUID id,
                                                                                              Authentication auth) {
        EventBooking booking = contact.event(id);
        ContactAccess.Role role = contact.roleOn(booking, auth);
        return ResponseEntity.ok(eventBookingStaffService.listAssignmentsEnriched(id).stream()
                .map(s -> contact.view(s, booking, role)).toList());
    }

    @PostMapping("/{id}/assign-staff")
    public ResponseEntity<List<EventBookingStaff>> assignStaff(Authentication auth,
                                                                @PathVariable UUID id,
                                                                @RequestBody AssignStaffRequest req) {
        UUID userId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(eventBookingStaffService.assign(userId, id, req));
    }

    @PostMapping("/{id}/staff/{staffId}/check-in")
    public ResponseEntity<EventBookingStaff> checkInStaff(Authentication auth,
                                                            @PathVariable UUID id,
                                                            @PathVariable UUID staffId,
                                                            @RequestParam(required = false) String otp) {
        UUID userId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(eventBookingStaffService.checkIn(userId, id, staffId, otp));
    }

    @PostMapping("/{id}/staff/{staffId}/no-show")
    public ResponseEntity<EventBookingStaff> markNoShow(Authentication auth,
                                                         @PathVariable UUID id,
                                                         @PathVariable UUID staffId) {
        UUID userId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(eventBookingStaffService.markNoShow(userId, id, staffId));
    }

    @PostMapping("/{id}/staff/{staffId}/rate")
    public ResponseEntity<EventBookingStaff> rateStaff(Authentication auth,
                                                        @PathVariable UUID id,
                                                        @PathVariable UUID staffId,
                                                        @RequestParam int stars,
                                                        @RequestParam(required = false) String comment) {
        UUID userId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(eventBookingStaffService.rate(userId, id, staffId, stars, comment));
    }

    // ── Vendor assignment (admin assigns external vendor to a bespoke booking) ──

    @GetMapping("/{id}/vendor")
    public ResponseEntity<VendorAssignmentResponse> getActiveVendor(@PathVariable UUID id, Authentication auth) {
        EventBooking booking = contact.event(id);
        ContactAccess.Role role = contact.roleOn(booking, auth);
        VendorAssignmentResponse a = contact.view(eventBookingVendorService.activeForBooking(id), booking, role);
        if (a == null) return ResponseEntity.noContent().build();
        return ResponseEntity.ok(a);
    }

    @GetMapping("/{id}/vendors")
    public ResponseEntity<List<VendorAssignmentResponse>> listVendorHistory(Authentication auth,
                                                                             @PathVariable UUID id) {
        requireAdmin(auth);
        return ResponseEntity.ok(eventBookingVendorService.listForBooking(id));
    }

    @PostMapping("/{id}/assign-vendor")
    public ResponseEntity<VendorAssignmentResponse> assignVendor(Authentication auth,
                                                                  @PathVariable UUID id,
                                                                  @RequestBody AssignVendorRequest req) {
        requireAdmin(auth);
        return ResponseEntity.ok(eventBookingVendorService.assign(id, req));
    }

    @PostMapping("/{id}/vendor/{assignmentId}/confirm")
    public ResponseEntity<VendorAssignmentResponse> confirmVendor(Authentication auth,
                                                                   @PathVariable UUID id,
                                                                   @PathVariable UUID assignmentId) {
        requireAdmin(auth);
        return ResponseEntity.ok(eventBookingVendorService.confirm(id, assignmentId));
    }

    @PostMapping("/{id}/vendor/{assignmentId}/delivered")
    public ResponseEntity<VendorAssignmentResponse> markVendorDelivered(Authentication auth,
                                                                         @PathVariable UUID id,
                                                                         @PathVariable UUID assignmentId) {
        requireAdmin(auth);
        return ResponseEntity.ok(eventBookingVendorService.markDelivered(id, assignmentId));
    }

    @PostMapping("/{id}/vendor/{assignmentId}/cancel")
    public ResponseEntity<VendorAssignmentResponse> cancelVendor(Authentication auth,
                                                                  @PathVariable UUID id,
                                                                  @PathVariable UUID assignmentId,
                                                                  @RequestParam(required = false) String reason) {
        requireAdmin(auth);
        return ResponseEntity.ok(eventBookingVendorService.cancel(id, assignmentId, reason));
    }

    /** The vendor's private job page and a ready WhatsApp message. Nothing is sent from here. */
    @PostMapping("/{id}/vendor/{assignmentId}/job-link")
    public ResponseEntity<?> vendorJobLink(Authentication auth, @PathVariable UUID id, @PathVariable UUID assignmentId) {
        requireAdmin(auth);
        try {
            return ResponseEntity.ok(vendorJobLinkService.linkFor(id, assignmentId));
        } catch (com.safar.services.service.VendorJobLinkService.JobLinkException e) {
            return ResponseEntity.status(e.status()).body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/{id}/vendor/{assignmentId}/mark-paid")
    public ResponseEntity<VendorAssignmentResponse> markVendorPaid(Authentication auth,
                                                                    @PathVariable UUID id,
                                                                    @PathVariable UUID assignmentId,
                                                                    @RequestBody MarkVendorPayoutRequest req) {
        requireAdmin(auth);
        return ResponseEntity.ok(eventBookingVendorService.markPaid(id, assignmentId, req));
    }

    @PostMapping("/{id}/quote")
    public ResponseEntity<EventBooking> quoteEvent(Authentication auth,
                                                    @PathVariable UUID id,
                                                    @RequestParam Long totalAmountPaise) {
        UUID chefId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(contact.partnerView(eventBookingService.quoteEvent(chefId, id, totalAmountPaise)));
    }

    @PostMapping("/{id}/confirm")
    public ResponseEntity<EventBooking> confirmEvent(Authentication auth,
                                                      @PathVariable UUID id) {
        UUID customerId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(eventBookingService.confirmEvent(customerId, id));
    }

    @PostMapping("/{id}/advance-paid")
    public ResponseEntity<EventBooking> markAdvancePaid(Authentication auth,
                                                         @PathVariable UUID id,
                                                         @RequestParam String razorpayOrderId,
                                                         @RequestParam String razorpayPaymentId) {
        UUID customerId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(eventBookingService.markAdvancePaid(customerId, id,
                razorpayOrderId, razorpayPaymentId));
    }

    @PostMapping("/{id}/complete")
    public ResponseEntity<EventBooking> completeEvent(Authentication auth,
                                                       @PathVariable UUID id) {
        UUID chefId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(contact.partnerView(eventBookingService.completeEvent(chefId, id)));
    }

    @PostMapping("/{id}/start-job")
    public ResponseEntity<EventBooking> startJob(Authentication auth,
                                                  @PathVariable UUID id,
                                                  @RequestParam String otp) {
        UUID chefId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(contact.partnerView(eventBookingService.startJob(chefId, id, otp)));
    }

    @PostMapping("/{id}/pay-balance")
    public ResponseEntity<EventBooking> payBalance(Authentication auth,
                                                    @PathVariable UUID id,
                                                    @RequestParam String razorpayOrderId,
                                                    @RequestParam String razorpayPaymentId) {
        UUID customerId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(eventBookingService.payBalance(customerId, id,
                razorpayOrderId, razorpayPaymentId));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<EventBooking> cancelEvent(Authentication auth,
                                                     @PathVariable UUID id,
                                                     @RequestParam(required = false) String reason) {
        UUID userId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(contact.view(eventBookingService.cancelEvent(userId, id, reason), auth));
    }

    @PostMapping("/{id}/rate")
    public ResponseEntity<EventBooking> rateEvent(Authentication auth,
                                                   @PathVariable UUID id,
                                                   @RequestParam int rating,
                                                   @RequestParam(required = false) String comment,
                                                   @RequestParam(required = false) Integer quality,
                                                   @RequestParam(required = false) Integer punctuality,
                                                   @RequestParam(required = false) Integer value,
                                                   @RequestBody(required = false) ReviewMediaRequest media) {
        UUID customerId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(eventBookingService.rateEvent(customerId, id, rating, comment, quality, punctuality, value, media));
    }

    @PutMapping("/{id}")
    public ResponseEntity<EventBooking> modifyEvent(Authentication auth,
                                                     @PathVariable UUID id,
                                                     @RequestBody ModifyEventBookingRequest req) {
        UUID customerId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(eventBookingService.modifyEventBooking(customerId, id, req));
    }

    @GetMapping("/my")
    public ResponseEntity<List<EventBooking>> getMyEvents(Authentication auth) {
        UUID customerId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(eventBookingService.getMyEvents(customerId));
    }

    @GetMapping("/chef")
    public ResponseEntity<List<EventBooking>> getChefEvents(Authentication auth) {
        UUID chefId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(eventBookingService.getChefEvents(chefId).stream().map(contact::partnerView).toList());
    }

    // ── V28: vendor-facing endpoints (self-service ServiceListing vendors) ──

    /** Bookings already assigned to the authenticated vendor. */
    @GetMapping("/vendor/my")
    public ResponseEntity<List<EventBooking>> getMyVendorBookings(Authentication auth) {
        UUID vendorUserId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(eventBookingService.getMyVendorBookings(vendorUserId).stream()
                .map(contact::partnerView).toList());
    }

    /** Open inquiries the authenticated vendor could claim (unassigned, type+city match). */
    @GetMapping("/vendor/inquiries")
    public ResponseEntity<List<EventBooking>> getOpenInquiries(Authentication auth) {
        UUID vendorUserId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(eventBookingService.getOpenInquiriesForVendor(vendorUserId).stream()
                .map(contact::openRequestView).toList());
    }

    /** Self-claim an open inquiry. Idempotent for the same vendor; rejects if already claimed by another. */
    @PostMapping("/{id}/claim")
    public ResponseEntity<EventBookingVendor> claimEvent(Authentication auth, @PathVariable UUID id) {
        UUID vendorUserId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(eventBookingService.claimBooking(vendorUserId, id));
    }

    public record DepositReturnRequest(Long keepPaise, String reason, String photoUrl) {}

    /**
     * Appliance rentals: the vendor confirms the items came back, optionally keeping part of the
     * refundable deposit for damage (reason required). The rest is refunded to the customer.
     */
    @PostMapping("/{id}/vendor-deposit-return")
    public ResponseEntity<EventBooking> vendorDepositReturn(Authentication auth, @PathVariable UUID id,
                                                            @RequestBody(required = false) DepositReturnRequest req) {
        UUID vendorUserId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(contact.partnerView(depositService.vendorReturn(vendorUserId, id,
                req == null ? null : req.keepPaise(), req == null ? null : req.reason(), req == null ? null : req.photoUrl())));
    }

    /** V29 — Self-service vendor marks the booking complete (after job is done). */
    @PostMapping("/{id}/complete-as-vendor")
    public ResponseEntity<EventBooking> completeAsVendor(Authentication auth, @PathVariable UUID id) {
        UUID vendorUserId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(contact.partnerView(eventBookingService.completeAsVendor(vendorUserId, id)));
    }

    /**
     * V29 — Self-service vendor starts the job after entering the OTP the
     * customer shared. Mirrors /start-job but authorizes via PartnerVendor.
     */
    @PostMapping("/{id}/start-job-as-vendor")
    public ResponseEntity<EventBooking> startJobAsVendor(Authentication auth,
                                                          @PathVariable UUID id,
                                                          @RequestParam String otp) {
        UUID vendorUserId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(contact.partnerView(eventBookingService.startJobAsVendor(vendorUserId, id, otp)));
    }

    /**
     * V29 — Vendor pushes their current location + ETA. Customer's tracking
     * panel reads this. Authorization handled in service: caller must be the
     * assigned vendor on this booking.
     */
    @PostMapping("/{id}/location")
    public ResponseEntity<EventBooking> updateLocation(
            Authentication auth,
            @PathVariable UUID id,
            @RequestParam Double lat,
            @RequestParam Double lng,
            @RequestParam(required = false) Integer etaMinutes) {
        UUID vendorUserId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(
                contact.partnerView(eventBookingService.updateVendorLocation(vendorUserId, id, lat, lng, etaMinutes)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<EventBooking> get(@PathVariable UUID id, Authentication auth) {
        return ResponseEntity.ok(contact.view(contact.event(id), auth));
    }
}
