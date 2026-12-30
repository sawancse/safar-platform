package com.safar.services.controller;

import com.safar.services.dto.*;
import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.VendorKycDocument;
import com.safar.services.service.KycDocumentService;
import com.safar.services.service.ServiceListingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Vendor-facing endpoints for managing their own service listings.
 *
 * Public: GET /api/v1/services/listings, GET /api/v1/services/listings/{slug}
 * Vendor: GET /api/v1/services/listings/me, lifecycle transitions
 *
 * Admin endpoints live in {@link AdminServiceListingController}.
 */
@RestController
@RequestMapping("/api/v1/services/listings")
@RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class ServiceListingController {

    private final ServiceListingService listingService;
    private final com.safar.services.service.CommissionRateService commissionRates;
    private final com.safar.services.service.VendorInviteService inviteService;
    private final KycDocumentService kycService;
    private final com.safar.services.service.ServiceAvailabilityService availabilityService;
    private final com.safar.services.service.VenueBookingService venueBookingService;
    private final com.safar.services.service.ServiceSearchService searchService;
    private final com.safar.services.service.ListingReviewService reviewService;
    private final com.safar.services.service.PartnerAgreementClient partnerAgreements;

    private UUID userId(Authentication auth) {
        return UUID.fromString(auth.getName());
    }

    private boolean isAdmin(Authentication auth) {
        return auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
    }

    // ── Public (no auth) ────────────────────────────────────

    @GetMapping
    public ResponseEntity<List<ServiceListingResponse>> listVerified(
            @RequestParam(required = false) String serviceType,
            @RequestParam(required = false) String city,
            @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate availableOn) {
        List<ServiceListing> listings = listingService.listVerified(serviceType, city, availableOn);
        return ResponseEntity.ok(listings.stream().map(ServiceListingResponse::from).toList());
    }

    /**
     * Public: location-first search across all service types (web /services/search).
     * GET /api/v1/services/listings/search?type=CAKE_DESIGNER&kind=(VENUE: BANQUET_HALL|LAWN|…)&q=&where=Bangalore|560095&lat=&lng=
     *     &availableOn=2026-12-20&minRating=4&topRated=false&onRequest=true&maxKm=25&sort=recommended|distance|rating|price
     */
    @GetMapping("/search")
    public ResponseEntity<com.safar.services.service.ServiceSearchService.Result> search(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String where,
            @RequestParam(required = false) String pincode,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lng,
            @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate availableOn,
            @RequestParam(required = false) Double minRating,
            @RequestParam(defaultValue = "false") boolean topRated,
            @RequestParam(defaultValue = "true") boolean onRequest,
            @RequestParam(required = false) Integer maxKm,
            @RequestParam(required = false) String sort) {
        return ResponseEntity.ok(searchService.search(new com.safar.services.service.ServiceSearchService.Query(
                type, kind, q, where, pincode, lat, lng, availableOn, minRating, topRated, onRequest, maxKm, sort)));
    }

    /** Public: phone GPS → area, city and pincode for the location box ("Use my location"). */
    @GetMapping("/locate")
    public ResponseEntity<?> locate(@RequestParam double lat, @RequestParam double lng) {
        return searchService.locate(lat, lng)
                .<ResponseEntity<?>>map(p -> ResponseEntity.ok(java.util.Map.of(
                        "label", java.util.Objects.toString(p.label(), ""),
                        "area", java.util.Objects.toString(p.area(), ""),
                        "city", java.util.Objects.toString(p.city(), ""),
                        "state", java.util.Objects.toString(p.state(), ""),
                        "pincode", java.util.Objects.toString(p.pincode(), ""))))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    /** Public: average stars per service type (category pages: "★ 4.8 from 120 reviews"). */
    @GetMapping("/ratings-by-type")
    public ResponseEntity<List<com.safar.services.service.ListingReviewService.TypeRating>> ratingsByType() {
        return ResponseEntity.ok(reviewService.ratingsByType());
    }

    /** Vendor: reviews on all my listings, newest first. */
    @GetMapping("/me/reviews")
    public ResponseEntity<List<com.safar.services.service.ListingReviewService.VendorReview>> myReviews(Authentication auth) {
        return ResponseEntity.ok(reviewService.myReviews(userId(auth)));
    }

    /** Vendor: add / edit / (blank) remove my public reply to a review. Body: {"reply": "..."} */
    @PostMapping("/me/reviews/{bookingId}/reply")
    public ResponseEntity<StorefrontReviewResponse> replyToReview(Authentication auth, @PathVariable UUID bookingId,
                                                                  @RequestBody java.util.Map<String, String> body) {
        return ResponseEntity.ok(reviewService.reply(userId(auth), bookingId, body == null ? null : body.get("reply")));
    }

    /** Public: cities with verified vendors, most first (location suggestions). */
    @GetMapping("/cities")
    public ResponseEntity<List<java.util.Map<String, Object>>> cities() {
        return ResponseEntity.ok(searchService.cities());
    }

    @GetMapping("/by-slug/{slug}")
    public ResponseEntity<ServiceListingResponse> getBySlug(@PathVariable String slug) {
        return ResponseEntity.ok(ServiceListingResponse.from(listingService.getBySlug(slug)));
    }

    /** Public: customer reviews (rating + comment) for a vendor's storefront. */
    @GetMapping("/{id}/reviews")
    public ResponseEntity<List<StorefrontReviewResponse>> reviews(@PathVariable UUID id) {
        return ResponseEntity.ok(listingService.listReviews(id));
    }

    /**
     * Public: does the vendor serve this location?
     * GET /api/v1/services/listings/{id}/coverage?pincode=560087&city=Bangalore
     */
    @GetMapping("/{id}/coverage")
    public ResponseEntity<java.util.Map<String, Object>> coverage(@PathVariable UUID id,
                                                                  @RequestParam(required = false) String city,
                                                                  @RequestParam(required = false) String pincode) {
        var r = listingService.coverage(id, city, pincode);
        return ResponseEntity.ok(java.util.Map.of(
                "status", r.status().name(),
                "served", r.served(),
                "message", r.message()));
    }

    // ── Vendor-owned ────────────────────────────────────────

    @GetMapping("/me")
    public ResponseEntity<List<ServiceListingResponse>> listMine(Authentication auth) {
        return ResponseEntity.ok(listingService.listByVendor(userId(auth)).stream()
                .map(l -> ServiceListingResponse.from(l, commissionRates.effectiveRate(l))).toList());
    }

    /** The vendor's face video KYC — one per vendor, shared by all their listings. 204 if none. */
    @GetMapping("/me/face-video")
    public ResponseEntity<KycDocumentResponse> getMyFaceVideo(Authentication auth) {
        return kycService.findVendorFaceVideo(userId(auth))
                .map(d -> ResponseEntity.ok(KycDocumentResponse.from(d)))
                .orElse(ResponseEntity.noContent().build());
    }

    /** Record / replace the vendor's face video. Body: {documentUrl, documentNumber (spoken code)}. */
    @PostMapping("/me/face-video")
    public ResponseEntity<KycDocumentResponse> uploadMyFaceVideo(@RequestBody java.util.Map<String, String> body,
                                                                 Authentication auth) {
        String url = body.get("documentUrl");
        if (url == null || url.isBlank()) throw new IllegalArgumentException("documentUrl required");
        VendorKycDocument doc = kycService.uploadVendorFaceVideo(userId(auth), url, body.get("documentNumber"));
        return ResponseEntity.status(HttpStatus.CREATED).body(KycDocumentResponse.from(doc));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ServiceListingResponse> get(@PathVariable UUID id, Authentication auth) {
        ServiceListing listing = listingService.get(id);
        // Public if VERIFIED; otherwise must be the owner
        if (!listing.getStatus().name().equals("VERIFIED")
                && (auth == null || !listing.getVendorUserId().equals(userId(auth)))) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "Listing not yet verified");
        }
        return ResponseEntity.ok(ServiceListingResponse.from(listing));
    }

    /**
     * Owner only: every saved field of the listing, keyed the way the onboarding
     * wizard sends them (shared fields + type attributes), so a vendor can reopen
     * a draft — e.g. after the team rejected it — fix it and submit again.
     */
    @GetMapping("/{id}/edit-data")
    public ResponseEntity<java.util.Map<String, Object>> editData(@PathVariable UUID id, Authentication auth) {
        return ResponseEntity.ok(listingService.editData(id, userId(auth)));
    }

    @PostMapping
    public ResponseEntity<ServiceListingResponse> create(@RequestBody CreateServiceListingRequest req,
                                                         @RequestParam(name = "invite", required = false) String inviteToken,
                                                         Authentication auth) {
        var created = listingService.create(req, userId(auth));
        try {
            inviteService.linkListing(inviteToken, created.getId());
        } catch (RuntimeException e) {
            log.warn("Couldn't link invite to listing {}: {}", created.getId(), e.getMessage());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(ServiceListingResponse.from(created));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<ServiceListingResponse> update(@PathVariable UUID id,
                                                         @RequestBody UpdateServiceListingRequest req,
                                                         Authentication auth) {
        return ResponseEntity.ok(ServiceListingResponse.from(
                listingService.update(id, req, userId(auth))));
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<ServiceListingResponse> submit(@PathVariable UUID id, Authentication auth) {
        var submitted = listingService.submit(id, userId(auth));
        try {
            inviteService.markSubmittedByListing(id);
        } catch (RuntimeException e) {
            log.warn("Couldn't mark invite submitted for listing {}: {}", id, e.getMessage());
        }
        partnerAgreements.ensureFor(submitted);   // vendor/driver partner agreement, fail-soft
        return ResponseEntity.ok(ServiceListingResponse.from(submitted));
    }

    // ── KYC documents ───────────────────────────────────────

    @PostMapping("/{id}/kyc-documents")
    public ResponseEntity<KycDocumentResponse> uploadKyc(@PathVariable UUID id,
                                                         @RequestBody UploadKycDocumentRequest req,
                                                         Authentication auth) {
        VendorKycDocument doc = kycService.upload(id, req, userId(auth));
        return ResponseEntity.status(HttpStatus.CREATED).body(KycDocumentResponse.from(doc));
    }

    @GetMapping("/{id}/kyc-documents")
    public ResponseEntity<List<KycDocumentResponse>> listKyc(@PathVariable UUID id, Authentication auth) {
        return ResponseEntity.ok(kycService.listForListing(id, userId(auth), isAdmin(auth))
                .stream().map(KycDocumentResponse::from).toList());
    }

    // ── Availability calendar (V23 table; CRUD added here) ──────

    /** Public: a listing's calendar in a date window. */
    @GetMapping("/{id}/availability")
    public ResponseEntity<List<AvailabilityResponse>> getAvailability(
            @PathVariable UUID id,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate from,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate to) {
        return ResponseEntity.ok(availabilityService.list(id, from, to));
    }

    /** Vendor: open / block a batch of dates on their own listing. */
    /** Driver partner's rate card — replaced whole, validated server-side. */
    @PutMapping("/{id}/driver-rates")
    public ResponseEntity<ServiceListingResponse> setDriverRates(@PathVariable UUID id,
                                                                 @RequestBody java.util.Map<String, Object> body,
                                                                 Authentication auth) {
        return ResponseEntity.ok(ServiceListingResponse.from(
                listingService.updateDriverRates(id, body, userId(auth))));
    }

    /** Venue rate card — sessions, rental, guest limits, menu packages, spaces; replaced whole. */
    @PutMapping("/{id}/venue-pricing")
    public ResponseEntity<ServiceListingResponse> setVenuePricing(@PathVariable UUID id,
                                                                  @RequestBody java.util.Map<String, Object> body,
                                                                  Authentication auth) {
        return ResponseEntity.ok(ServiceListingResponse.from(
                listingService.updateVenuePricing(id, body, userId(auth))));
    }

    /** Public: per-session status (BOOKED / BLACKOUT / HIGH_DEMAND) on dates that aren't fully open. */
    @GetMapping("/{id}/venue-calendar")
    public ResponseEntity<List<java.util.Map<String, Object>>> venueCalendar(
            @PathVariable UUID id,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate from,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate to) {
        return ResponseEntity.ok(venueBookingService.calendar(id, from, to));
    }

    @PutMapping("/{id}/availability")
    public ResponseEntity<List<AvailabilityResponse>> setAvailability(
            @PathVariable UUID id,
            @RequestBody SetAvailabilityRequest req,
            Authentication auth) {
        return ResponseEntity.ok(availabilityService.set(id, userId(auth), req));
    }

    @PostMapping("/{id}/pause")
    public ResponseEntity<ServiceListingResponse> pause(@PathVariable UUID id, Authentication auth) {
        return ResponseEntity.ok(ServiceListingResponse.from(
                listingService.pause(id, userId(auth))));
    }

    @PostMapping("/{id}/resume")
    public ResponseEntity<ServiceListingResponse> resume(@PathVariable UUID id, Authentication auth) {
        return ResponseEntity.ok(ServiceListingResponse.from(
                listingService.resume(id, userId(auth))));
    }
}
