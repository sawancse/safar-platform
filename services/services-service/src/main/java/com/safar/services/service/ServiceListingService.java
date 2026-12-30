package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.dto.CreateServiceListingRequest;
import com.safar.services.dto.StorefrontReviewResponse;
import com.safar.services.dto.UpdateServiceListingRequest;
import com.safar.services.entity.*;
import com.safar.services.entity.enums.ServiceListingStatus;
import com.safar.services.entity.enums.ServiceListingType;
import com.safar.services.entity.enums.VendorServiceType;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.PartnerVendorRepository;
import com.safar.services.repository.ServiceListingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Lifecycle manager for service_listings.
 *
 * State machine:
 *   DRAFT  -- submit -->  PENDING_REVIEW  (KYC gate enforced)
 *   PENDING_REVIEW  -- approve -->  VERIFIED
 *   PENDING_REVIEW  -- reject  -->  DRAFT (with reason)
 *   VERIFIED  -- pause (vendor)  --> PAUSED
 *   PAUSED    -- resume         --> VERIFIED
 *   any       -- suspend (admin) --> SUSPENDED
 *   SUSPENDED -- restore (admin) --> DRAFT
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ServiceListingService {

    private final ServiceListingRepository repo;
    private final ServiceListingPublishValidator publishValidator;
    private final VendorBankService vendorBankService;
    private final ObjectMapper objectMapper;
    private final ResilientKafkaService kafka;
    private final PartnerVendorRepository partnerVendorRepo;
    private final UserClient userClient;
    private final EventBookingRepository eventBookingRepo;
    private final KycDocumentService kycDocumentService;
    private final CookVendorService cookVendors;

    // ── Public storefront reviews ───────────────────────────
    @Transactional(readOnly = true)
    public List<StorefrontReviewResponse> listReviews(UUID listingId) {
        return eventBookingRepo.findReviewsForListing(listingId).stream()
                .map(StorefrontReviewResponse::from)
                .toList();
    }

    // ── Create / Update ─────────────────────────────────────

    @Transactional
    public ServiceListing create(CreateServiceListingRequest req, UUID vendorUserId) {
        if (req.serviceType() == null) throw new IllegalArgumentException("serviceType required");
        if (req.businessName() == null || req.businessName().isBlank())
            throw new IllegalArgumentException("businessName required");
        // Slugify guard: always persist a clean, unique lowercase-hyphenated slug.
        // The onboarding wizard has shipped garbage slugs ("urga Pandit", free text),
        // so normalize here and derive from businessName when blank.
        String rawSlug = (req.vendorSlug() != null && !req.vendorSlug().isBlank())
                ? req.vendorSlug() : req.businessName();
        String finalSlug = uniqueSlug(slugify(rawSlug));

        ServiceListingType type;
        try {
            type = ServiceListingType.valueOf(req.serviceType());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown serviceType: " + req.serviceType());
        }

        if (type == ServiceListingType.COOK) cookVendors.requireNoOtherListing(vendorUserId);

        Map<String, Object> combined = sharedFields(req);
        combined.put("vendorSlug", finalSlug);          // override any raw/garbage slug from the request
        combined.put("vendorUserId", vendorUserId);
        combined.put("status", ServiceListingStatus.DRAFT.name());
        combined.put("trustTier", "LISTED");
        combined.put("ratingCount", 0);
        combined.put("completedBookingsCount", 0);
        if (req.typeAttributes() != null) combined.putAll(req.typeAttributes());
        combined.remove("rateCard");   // set via updateDriverRates only
        combined.remove("chefProfileId");   // set on approval only
        com.safar.services.privacy.PublicText.checkListing(combined, null);

        ServiceListing entity = objectMapper.convertValue(combined, entityClassFor(type));
        // Tent houses quote each job (site, size, days), so they start as request-first;
        // the vendor can switch to pay-at-checkout later.
        if (entity instanceof TentHouseAttributes && entity.getBookingMode() == null) entity.setBookingMode("REQUEST_FIRST");
        // Carpenters and interior designers price after a site visit (V44).
        if (SiteVisitRules.isSiteVisitType(type.name()) && entity.getBookingMode() == null) entity.setBookingMode("REQUEST_FIRST");
        ServiceListing saved = repo.save(entity);
        // service_type is the JOINED-inheritance @DiscriminatorColumn (insertable=false),
        // so Hibernate writes the column from @DiscriminatorValue but does NOT populate the
        // in-memory field until reload — set it so the create response carries the type.
        saved.setServiceType(type.name());
        log.info("Created DRAFT service listing {} type={} vendor={}",
                saved.getId(), type, vendorUserId);
        return saved;
    }

    /**
     * Material fields — edits to these on a VERIFIED listing route to
     * pending_changes for admin re-review. Everything else applies silently.
     *
     * Why these specifically:
     *  - businessName + slug = vendor identity, drives URL stability
     *  - pricingPattern + pricingFormula = customer expectation guarantee;
     *    a vendor silently changing per-kg from 500 to 5000 mid-day would
     *    break trust
     *  - homeCity / homeAddress / homePincode = legal coverage scope; can
     *    affect FSSAI jurisdiction etc.
     */
    private static final Set<String> MATERIAL_FIELDS = Set.of(
            "businessName", "vendorSlug",
            "pricingPattern", "pricingFormula",
            "homeCity", "homeAddress", "homePincode",
            "address", "venueType"                  // VENUE: where the venue is and what it is
    );

    @Transactional
    public ServiceListing update(UUID listingId, UpdateServiceListingRequest req, UUID vendorUserId) {
        ServiceListing existing = mustOwn(listingId, vendorUserId);

        ServiceListingStatus s = existing.getStatus();
        if (s == ServiceListingStatus.SUSPENDED) {
            throw new IllegalStateException("Cannot edit a SUSPENDED listing — contact support");
        }
        if (s == ServiceListingStatus.PENDING_REVIEW) {
            throw new IllegalStateException(
                    "Listing is awaiting admin review — cannot edit until approved or rejected");
        }

        Map<String, Object> patch = sharedFieldsFromUpdate(req);
        if (req.typeAttributes() != null) patch.putAll(req.typeAttributes());
        // The driver rate card has its own validated endpoint (updateDriverRates); a generic
        // Jackson merge would append to the cars list instead of replacing it.
        patch.remove("rateCard");
        patch.remove("chefProfileId");
        com.safar.services.privacy.PublicText.checkListing(patch, existing);

        // VERIFIED + PAUSED listings: split patch into material (re-review)
        // and non-material (apply silently).
        if (s == ServiceListingStatus.VERIFIED || s == ServiceListingStatus.PAUSED) {
            return applyEditPostVerified(existing, patch, vendorUserId);
        }

        // DRAFT — no gate, apply directly.
        applyPatch(existing, patch);
        ServiceListing saved = repo.save(existing);
        log.info("Updated DRAFT service listing {} by vendor {}", saved.getId(), vendorUserId);
        return saved;
    }

    /**
     * Driver partner sets their rate card (driver-only and/or cars priced per km / daily,
     * fuel included / customer pays / by mileage). Validated by DriverRateCard and replaced
     * whole. Rates aren't material: they apply live, and every quote is reviewed by the
     * partner before the customer pays.
     */
    @Transactional
    public ServiceListing updateDriverRates(UUID listingId, Map<String, Object> body, UUID vendorUserId) {
        ServiceListing existing = mustOwn(listingId, vendorUserId);
        if (!(existing instanceof DriverAttributes d)) {
            throw new IllegalArgumentException("Rate cards are only for driver partners");
        }
        if (existing.getStatus() == ServiceListingStatus.SUSPENDED) {
            throw new IllegalStateException("Cannot edit a SUSPENDED listing — contact support");
        }
        DriverRateCard.Card card = DriverRateCard.parse(body);
        if (card.offer() != null) {
            if (card.offer().to().isBefore(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")))) {
                throw new IllegalArgumentException("Offer: the last trip date has already passed");
            }
            com.safar.services.privacy.PublicText.check("offer name", card.offer().title(), null);
        }
        d.setRateCard(DriverRateCard.toMap(card));
        ServiceListing saved = repo.save(d);
        log.info("Driver rate card updated on listing {} by vendor {}", listingId, vendorUserId);
        return saved;
    }

    /**
     * Venue sets its rate card: sessions, rental per session, guest limits, per-plate menu
     * packages and spaces. Validated by VenueRateCard and replaced whole; the cheapest veg /
     * non-veg plate and the capacity are copied to columns for browse filters. Like driver
     * rates, prices apply live: every request is reviewed by the venue before the customer pays.
     */
    @Transactional
    public ServiceListing updateVenuePricing(UUID listingId, Map<String, Object> body, UUID vendorUserId) {
        ServiceListing existing = mustOwn(listingId, vendorUserId);
        if (!(existing instanceof VenueAttributes v)) {
            throw new IllegalArgumentException("Venue pricing is only for venues");
        }
        if (existing.getStatus() == ServiceListingStatus.SUSPENDED) {
            throw new IllegalStateException("Cannot edit a SUSPENDED listing — contact support");
        }
        VenueRateCard.Card card = VenueRateCard.parse(body);
        v.setPricing(VenueRateCard.toMap(card));
        v.setVegPlatePaise(card.cheapest("VEG"));
        v.setNonvegPlatePaise(card.cheapest("NON_VEG"));
        v.setMaxGuests(card.maxGuests());
        ServiceListing saved = repo.save(v);
        log.info("Venue pricing updated on listing {} by vendor {}", listingId, vendorUserId);
        return saved;
    }

    private ServiceListing applyEditPostVerified(ServiceListing existing, Map<String, Object> patch, UUID vendorUserId) {
        Map<String, Object> material = new HashMap<>();
        Map<String, Object> nonMaterial = new HashMap<>();
        for (var entry : patch.entrySet()) {
            (MATERIAL_FIELDS.contains(entry.getKey()) ? material : nonMaterial).put(entry.getKey(), entry.getValue());
        }

        boolean nameCancelled = checkNewName(existing, material);

        // Non-material edits apply immediately
        if (!nonMaterial.isEmpty()) applyPatch(existing, nonMaterial);

        // Material edits go into pending_changes JSON; admin must approve
        if (nameCancelled) dropPendingName(existing);
        if (!material.isEmpty()) {
            try {
                Map<String, Object> existingPending = readPendingChanges(existing);
                existingPending.putAll(material);                    // merge over any prior pending edit
                existing.setPendingChanges(objectMapper.writeValueAsString(existingPending));
                existing.setHasPendingChanges(true);
                if (existing.getPendingChangesSubmittedAt() == null) {
                    existing.setPendingChangesSubmittedAt(OffsetDateTime.now());
                }
            } catch (Exception e) {
                throw new IllegalArgumentException("Could not stage pending change: " + e.getMessage(), e);
            }
            log.info("VERIFIED listing {} has {} material change(s) pending review",
                    existing.getId(), material.size());
        }

        ServiceListing saved = repo.save(existing);
        if (!nonMaterial.isEmpty() && saved instanceof CookAttributes cook) cookVendors.listingChanged(cook);
        log.info("Updated {} listing {} by vendor {} ({} non-material applied, {} material pending)",
                existing.getStatus(), saved.getId(), vendorUserId, nonMaterial.size(), material.size());
        return saved;
    }

    /**
     * A new business name must be usable. Asking for the name the listing already has is not a
     * change: it is taken out of the edit, and true is returned so a waiting rename is withdrawn.
     */
    private static boolean checkNewName(ServiceListing existing, Map<String, Object> material) {
        if (!material.containsKey("businessName")) return false;
        String name = String.valueOf(material.get("businessName")).trim().replaceAll("\\s+", " ");
        if (name.equals(existing.getBusinessName())) {
            material.remove("businessName");
            return true;
        }
        if (name.length() < 3 || name.length() > 100) {
            throw new IllegalArgumentException("Business name must be 3 to 100 characters");
        }
        material.put("businessName", name);
        return false;
    }

    private void dropPendingName(ServiceListing existing) {
        Map<String, Object> pending = readPendingChanges(existing);
        if (pending.remove("businessName") == null) return;
        try {
            existing.setPendingChanges(pending.isEmpty() ? null : objectMapper.writeValueAsString(pending));
        } catch (Exception e) {
            throw new IllegalArgumentException("Could not withdraw the new name: " + e.getMessage(), e);
        }
        if (pending.isEmpty()) {
            existing.setHasPendingChanges(false);
            existing.setPendingChangesSubmittedAt(null);
        }
    }

    private void applyPatch(ServiceListing existing, Map<String, Object> patch) {
        try {
            objectMapper.updateValue(existing, patch);
        } catch (Exception e) {
            throw new IllegalArgumentException("Could not apply update: " + e.getMessage(), e);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readPendingChanges(ServiceListing listing) {
        if (listing.getPendingChanges() == null || listing.getPendingChanges().isBlank()) {
            return new HashMap<>();
        }
        try {
            return new HashMap<>(objectMapper.readValue(listing.getPendingChanges(), Map.class));
        } catch (Exception e) {
            return new HashMap<>();
        }
    }

    /** Admin approves the staged material changes — merges into the live entity. */
    @Transactional
    public ServiceListing approvePendingChanges(UUID listingId, UUID adminUserId) {
        ServiceListing listing = get(listingId);
        if (!Boolean.TRUE.equals(listing.getHasPendingChanges())) {
            throw new IllegalStateException("No pending changes on this listing");
        }
        Map<String, Object> changes = readPendingChanges(listing);
        applyPatch(listing, changes);
        listing.setHasPendingChanges(false);
        listing.setPendingChanges(null);
        listing.setPendingChangesSubmittedAt(null);
        ServiceListing saved = repo.save(listing);
        if (changes.containsKey("businessName")) {   // booking screens read the name from the vendor record
            partnerVendorRepo.findByServiceListingId(listingId).ifPresent(v -> {
                v.setBusinessName(saved.getBusinessName());
                partnerVendorRepo.save(v);
            });
        }
        if (saved instanceof CookAttributes cook) cookVendors.listingChanged(cook);
        log.info("Approved pending changes ({} fields) on listing {} by admin {}",
                changes.size(), listingId, adminUserId);
        return saved;
    }

    /** Admin rejects the staged changes — entity is unchanged, pending is cleared. */
    @Transactional
    public ServiceListing rejectPendingChanges(UUID listingId, UUID adminUserId) {
        ServiceListing listing = get(listingId);
        if (!Boolean.TRUE.equals(listing.getHasPendingChanges())) {
            throw new IllegalStateException("No pending changes on this listing");
        }
        listing.setHasPendingChanges(false);
        listing.setPendingChanges(null);
        listing.setPendingChangesSubmittedAt(null);
        ServiceListing saved = repo.save(listing);
        log.info("Rejected pending changes on listing {} by admin {}", listingId, adminUserId);
        return saved;
    }

    @Transactional(readOnly = true)
    public List<ServiceListing> listWithPendingChanges() {
        return repo.findByHasPendingChangesTrue();
    }

    private Class<? extends ServiceListing> entityClassFor(ServiceListingType type) {
        return switch (type) {
            case CAKE_DESIGNER -> CakeAttributes.class;
            case SINGER -> SingerAttributes.class;
            case PANDIT -> PanditAttributes.class;
            case DECORATOR -> DecorAttributes.class;
            case STAFF_HIRE -> StaffAttributes.class;
            case APPLIANCE_RENTAL -> ApplianceRentalAttributes.class;
            case DRIVER_HIRE -> DriverAttributes.class;
            case VENUE -> VenueAttributes.class;
            case TENT_HOUSE -> TentHouseAttributes.class;
            case MEHENDI -> MehendiAttributes.class;
            case MAKEUP_ARTIST -> MakeupArtistAttributes.class;
            case INTERIOR_DESIGNER -> InteriorDesignerAttributes.class;
            case CARPENTER -> CarpenterAttributes.class;
            case COOK -> CookAttributes.class;
            // V2 types fall back to parent until child tables are added
            default -> throw new IllegalArgumentException(
                    "service_type " + type + " not yet supported in MVP");
        };
    }

    /** Normalize any text to a URL-safe slug: strip accents, lowercase, non-alnum -> hyphen, trim. */
    static String slugify(String input) {
        if (input == null) return "";
        String s = java.text.Normalizer.normalize(input, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");                 // drop accent marks
        return s.toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")              // any run of non-alnum -> single hyphen
                .replaceAll("(^-+)|(-+$)", "");             // trim leading/trailing hyphens
    }

    /** Ensure the slug is unique, appending -2, -3, … on collision. Falls back to "vendor" if empty. */
    private String uniqueSlug(String base) {
        String candidate = (base == null || base.isBlank()) ? "vendor" : base;
        String slug = candidate;
        int n = 2;
        while (repo.existsByVendorSlug(slug)) {
            slug = candidate + "-" + n++;
        }
        return slug;
    }

    private Map<String, Object> sharedFields(CreateServiceListingRequest req) {
        Map<String, Object> m = new HashMap<>();
        if (req.businessName() != null) m.put("businessName", req.businessName());
        if (req.vendorSlug() != null) m.put("vendorSlug", req.vendorSlug());
        if (req.heroImageUrl() != null) m.put("heroImageUrl", req.heroImageUrl());
        if (req.tagline() != null) m.put("tagline", req.tagline());
        if (req.aboutMd() != null) m.put("aboutMd", req.aboutMd());
        if (req.foundedYear() != null) m.put("foundedYear", req.foundedYear());
        if (req.cities() != null) m.put("cities", req.cities());
        if (req.homeCity() != null) m.put("homeCity", req.homeCity());
        if (req.homePincode() != null) m.put("homePincode", req.homePincode());
        if (req.homeAddress() != null) m.put("homeAddress", req.homeAddress());
        if (req.homeLat() != null) m.put("homeLat", req.homeLat());
        if (req.homeLng() != null) m.put("homeLng", req.homeLng());
        if (req.deliveryRadiusKm() != null) m.put("deliveryRadiusKm", req.deliveryRadiusKm());
        if (req.outstationCapable() != null) m.put("outstationCapable", req.outstationCapable());
        if (req.servicePincodes() != null) m.put("servicePincodes", ServiceCoverage.cleanPincodes(req.servicePincodes()));
        if (req.deliveryChannels() != null) m.put("deliveryChannels", req.deliveryChannels());
        if (req.pricingPattern() != null) m.put("pricingPattern", req.pricingPattern());
        if (req.pricingFormula() != null) m.put("pricingFormula", req.pricingFormula());
        if (req.calendarMode() != null) m.put("calendarMode", req.calendarMode());
        if (req.defaultLeadTimeHours() != null) m.put("defaultLeadTimeHours", req.defaultLeadTimeHours());
        if (req.cancellationPolicy() != null) m.put("cancellationPolicy", req.cancellationPolicy());
        if (req.cancellationTermsMd() != null) m.put("cancellationTermsMd", req.cancellationTermsMd());
        return m;
    }

    private Map<String, Object> sharedFieldsFromUpdate(UpdateServiceListingRequest req) {
        Map<String, Object> m = new HashMap<>();
        if (req.businessName() != null) m.put("businessName", req.businessName());
        if (req.vendorSlug() != null && !req.vendorSlug().isBlank()) m.put("vendorSlug", slugify(req.vendorSlug()));
        if (req.heroImageUrl() != null) m.put("heroImageUrl", req.heroImageUrl());
        if (req.tagline() != null) m.put("tagline", req.tagline());
        if (req.aboutMd() != null) m.put("aboutMd", req.aboutMd());
        if (req.foundedYear() != null) m.put("foundedYear", req.foundedYear());
        if (req.cities() != null) m.put("cities", cleanCities(req.cities()));
        if (req.homeCity() != null) m.put("homeCity", req.homeCity());
        if (req.homePincode() != null) m.put("homePincode", req.homePincode());
        if (req.homeAddress() != null) m.put("homeAddress", req.homeAddress());
        if (req.homeLat() != null) m.put("homeLat", req.homeLat());
        if (req.homeLng() != null) m.put("homeLng", req.homeLng());
        if (req.deliveryRadiusKm() != null) {
            if (req.deliveryRadiusKm() < 0) throw new IllegalArgumentException("deliveryRadiusKm must be non-negative");
            m.put("deliveryRadiusKm", req.deliveryRadiusKm());
        }
        if (req.outstationCapable() != null) m.put("outstationCapable", req.outstationCapable());
        if (req.servicePincodes() != null) m.put("servicePincodes", ServiceCoverage.cleanPincodes(req.servicePincodes()));
        if (req.deliveryChannels() != null) m.put("deliveryChannels", req.deliveryChannels());
        if (req.pricingPattern() != null) m.put("pricingPattern", req.pricingPattern());
        if (req.pricingFormula() != null) m.put("pricingFormula", req.pricingFormula());
        if (req.calendarMode() != null) m.put("calendarMode", req.calendarMode());
        if (req.defaultLeadTimeHours() != null) m.put("defaultLeadTimeHours", req.defaultLeadTimeHours());
        if (req.cancellationPolicy() != null) m.put("cancellationPolicy", req.cancellationPolicy());
        if (req.cancellationTermsMd() != null) m.put("cancellationTermsMd", req.cancellationTermsMd());
        if (req.bookingMode() != null) {
            if (!"PAY_ADVANCE".equals(req.bookingMode()) && !"REQUEST_FIRST".equals(req.bookingMode())) {
                throw new IllegalArgumentException("bookingMode must be PAY_ADVANCE or REQUEST_FIRST");
            }
            m.put("bookingMode", req.bookingMode());
        }
        return m;
    }

    /** Trim + drop blanks + de-dupe (case-insensitive), keeping the vendor's spelling. */
    private static List<String> cleanCities(List<String> raw) {
        java.util.LinkedHashMap<String, String> seen = new java.util.LinkedHashMap<>();
        for (String c : raw) {
            if (c == null || c.isBlank()) continue;
            String t = c.trim().replaceAll("\\s+", " ");
            seen.putIfAbsent(t.toLowerCase(java.util.Locale.ROOT), t);
        }
        return new java.util.ArrayList<>(seen.values());
    }

    // ── Reads ───────────────────────────────────────────────

    /** Public: does this listing's service area cover the given city / pincode? */
    @Transactional(readOnly = true)
    public ServiceCoverage.Result coverage(UUID listingId, String city, String pincode) {
        return ServiceCoverage.check(get(listingId), city, pincode);
    }

    @Transactional(readOnly = true)
    public ServiceListing get(UUID id) {
        return repo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Service listing not found: " + id));
    }

    @Transactional(readOnly = true)
    public ServiceListing getBySlug(String slug) {
        return repo.findByVendorSlug(slug)
                .orElseThrow(() -> new IllegalArgumentException("Service listing not found: " + slug));
    }

    @Transactional(readOnly = true)
    public List<ServiceListing> listByVendor(UUID vendorUserId) {
        return repo.findByVendorUserId(vendorUserId);
    }

    @Transactional(readOnly = true)
    public List<ServiceListing> listByStatus(ServiceListingStatus status) {
        return repo.findByStatus(status);
    }

    @Transactional(readOnly = true)
    public List<ServiceListing> listVerified(String serviceType, String city) {
        return listVerified(serviceType, city, null);
    }

    /**
     * Search VERIFIED listings, optionally filtered by service type, city, and
     * a date the vendor must be available on (Sprint 4 — date-availability
     * filter, competitive differentiator from The Knot).
     */
    @Transactional(readOnly = true)
    public List<ServiceListing> listVerified(String serviceType, String city, java.time.LocalDate availableOn) {
        String type = (serviceType != null && !serviceType.isBlank()) ? serviceType.trim() : null;
        String c = (city != null && !city.isBlank()) ? city.trim() : null;
        // Each filter applies on its own (a city-only search used to return every vendor).
        List<UUID> ids = availableOn != null
                ? repo.findVerifiedIdsAvailableOn(availableOn, type, c)
                : repo.findVerifiedIds(type, c);
        return ids.isEmpty() ? List.of() : repo.findAllById(ids);
    }

    /** The listing as a plain map (entity property names = wizard field keys). Owner only. */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public Map<String, Object> editData(UUID listingId, UUID vendorUserId) {
        ServiceListing listing = mustOwn(listingId, vendorUserId);
        Map<String, Object> data = objectMapper.convertValue(listing, Map.class);
        data.put("status", listing.getStatus().name());
        return data;
    }

    // ── Lifecycle transitions ───────────────────────────────

    @Transactional
    public ServiceListing submit(UUID listingId, UUID vendorUserId) {
        ServiceListing listing = mustOwn(listingId, vendorUserId);
        if (listing.getStatus() != ServiceListingStatus.DRAFT) {
            throw new IllegalStateException(
                    "Only DRAFT listings can be submitted; current=" + listing.getStatus());
        }
        if (listing instanceof CookAttributes cook && (cook.getDailyRateRupees() == null || cook.getDailyRateRupees() <= 0)) {
            throw new IllegalArgumentException("Enter your rate per day. Customers can't book you without it.");
        }
        publishValidator.validateOrThrow(listing);
        vendorBankService.requireSubmittable(listing.getVendorUserId());
        return transitionTo(listing, ServiceListingStatus.PENDING_REVIEW, vendorUserId, null);
    }

    @Transactional
    public ServiceListing approve(UUID listingId, UUID adminUserId) {
        ServiceListing listing = get(listingId);
        if (listing.getStatus() != ServiceListingStatus.PENDING_REVIEW) {
            throw new IllegalStateException(
                    "Only PENDING_REVIEW listings can be approved; current=" + listing.getStatus());
        }
        vendorBankService.requireVerified(listing.getVendorUserId());
        ServiceListing approved = transitionTo(listing, ServiceListingStatus.VERIFIED, adminUserId, null);
        kycDocumentService.verifyPendingOnApproval(approved, adminUserId);
        ensurePartnerVendorStub(approved);
        if (approved instanceof CookAttributes cook) cookVendors.approved(cook);
        return approved;
    }

    /**
     * V28 — keep partner_vendors in lockstep with self-service approvals so
     * vendor-side booking queries (assigned + open inquiries) and the existing
     * admin assignment picker both see this vendor. Idempotent: existing stubs
     * are refreshed in place.
     */
    private void ensurePartnerVendorStub(ServiceListing listing) {
        VendorServiceType svcType = mapToVendorType(listing.getServiceType());
        if (svcType == null) return;

        PartnerVendor stub = partnerVendorRepo.findByServiceListingId(listing.getId()).orElse(null);
        if (stub == null && svcType == VendorServiceType.COOK) {
            // A cook from before V66 may already have a row without a listing: keep its jobs and ratings
            stub = partnerVendorRepo.findAllByUserId(listing.getVendorUserId()).stream()
                    .filter(v -> v.getServiceType() == VendorServiceType.COOK && v.getServiceListingId() == null)
                    .findFirst().orElse(null);
            if (stub != null) {
                stub.setServiceListingId(listing.getId());
                stub.setKycStatus("VERIFIED");
            }
        }
        boolean isNew = stub == null;
        if (isNew) {
            stub = PartnerVendor.builder()
                    .serviceType(svcType)
                    .businessName(listing.getBusinessName())
                    .userId(listing.getVendorUserId())
                    .serviceListingId(listing.getId())
                    .kycStatus("VERIFIED")
                    .active(true)
                    .build();
        } else {
            stub.setBusinessName(listing.getBusinessName());
            stub.setUserId(listing.getVendorUserId());
            stub.setActive(true);
        }
        if (listing.getCities() != null && !listing.getCities().isEmpty()) {
            stub.setServiceCities(listing.getCities().toArray(new String[0]));
        } else if (listing.getHomeCity() != null) {
            stub.setServiceCities(new String[]{ listing.getHomeCity().toLowerCase() });
        }

        // Pull phone/email from the auth user-profile so admin /vendors view
        // and the customer-side VendorChip have working contact details.
        // Self-service vendors don't enter contact info in the wizard (they
        // signed up via OTP, so it's already on their user record). Fail-soft
        // — a flaky user-service must never block vendor approval.
        if ((stub.getPhone() == null || stub.getPhone().isBlank()
                || stub.getEmail() == null || stub.getEmail().isBlank())
                && listing.getVendorUserId() != null) {
            UserClient.UserInfo profile = userClient.getUser(listing.getVendorUserId());
            if (profile != null) {
                if ((stub.getPhone() == null || stub.getPhone().isBlank()) && profile.hasPhone()) {
                    stub.setPhone(profile.phone());
                }
                if ((stub.getEmail() == null || stub.getEmail().isBlank()) && profile.hasEmail()) {
                    stub.setEmail(profile.email());
                }
            }
        }

        partnerVendorRepo.save(stub);
        log.info("PartnerVendor stub {} for ServiceListing {} (user {}, type {}, phone={}, email={})",
                isNew ? "created" : "refreshed", listing.getId(), listing.getVendorUserId(), svcType,
                stub.getPhone() != null && !stub.getPhone().isBlank(),
                stub.getEmail() != null && !stub.getEmail().isBlank());
    }

    private static VendorServiceType mapToVendorType(String serviceListingType) {
        if (serviceListingType == null) return null;
        return switch (serviceListingType) {
            case "CAKE_DESIGNER" -> VendorServiceType.CAKE_DESIGNER;
            case "PANDIT"        -> VendorServiceType.PANDIT_PUJA;
            case "DECORATOR"     -> VendorServiceType.EVENT_DECOR;
            case "SINGER"        -> VendorServiceType.LIVE_MUSIC;
            case "STAFF_HIRE"    -> VendorServiceType.STAFF_HIRE;
            case "APPLIANCE_RENTAL" -> VendorServiceType.APPLIANCE_RENTAL;
            case "DRIVER_HIRE"   -> VendorServiceType.DRIVER_HIRE;
            case "VENUE"         -> VendorServiceType.VENUE;
            case "TENT_HOUSE"    -> VendorServiceType.TENT_HOUSE;
            case "MEHENDI"       -> VendorServiceType.MEHENDI;
            case "MAKEUP_ARTIST" -> VendorServiceType.MAKEUP_ARTIST;
            case "INTERIOR_DESIGNER" -> VendorServiceType.INTERIOR_DESIGNER;
            case "CARPENTER"     -> VendorServiceType.CARPENTER;
            case "COOK"          -> VendorServiceType.COOK;
            default             -> null;
        };
    }

    @Transactional
    public ServiceListing reject(UUID listingId, UUID adminUserId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Rejection reason required");
        }
        ServiceListing listing = get(listingId);
        if (listing.getStatus() != ServiceListingStatus.PENDING_REVIEW) {
            throw new IllegalStateException(
                    "Only PENDING_REVIEW listings can be rejected; current=" + listing.getStatus());
        }
        return transitionTo(listing, ServiceListingStatus.DRAFT, adminUserId, reason);
    }

    @Transactional
    public ServiceListing pause(UUID listingId, UUID vendorUserId) {
        ServiceListing listing = mustOwn(listingId, vendorUserId);
        if (listing.getStatus() != ServiceListingStatus.VERIFIED) {
            throw new IllegalStateException(
                    "Only VERIFIED listings can be paused; current=" + listing.getStatus());
        }
        return transitionTo(listing, ServiceListingStatus.PAUSED, vendorUserId, null);
    }

    @Transactional
    public ServiceListing resume(UUID listingId, UUID vendorUserId) {
        ServiceListing listing = mustOwn(listingId, vendorUserId);
        if (listing.getStatus() != ServiceListingStatus.PAUSED) {
            throw new IllegalStateException(
                    "Only PAUSED listings can be resumed; current=" + listing.getStatus());
        }
        return transitionTo(listing, ServiceListingStatus.VERIFIED, vendorUserId, null);
    }

    @Transactional
    public ServiceListing suspend(UUID listingId, UUID adminUserId, String reason) {
        ServiceListing listing = get(listingId);
        if (listing.getStatus() == ServiceListingStatus.SUSPENDED) {
            throw new IllegalStateException("Listing already suspended");
        }
        return transitionTo(listing, ServiceListingStatus.SUSPENDED, adminUserId, reason);
    }

    @Transactional
    public ServiceListing restore(UUID listingId, UUID adminUserId) {
        ServiceListing listing = get(listingId);
        if (listing.getStatus() != ServiceListingStatus.SUSPENDED) {
            throw new IllegalStateException(
                    "Only SUSPENDED listings can be restored; current=" + listing.getStatus());
        }
        return transitionTo(listing, ServiceListingStatus.DRAFT, adminUserId, null);
    }

    /** Admin-only escape hatch for metadata edits (e.g. commission override). */
    @Transactional
    public ServiceListing adminSaveListing(ServiceListing listing) {
        return repo.save(listing);
    }

    // ── Helpers ─────────────────────────────────────────────

    private ServiceListing mustOwn(UUID listingId, UUID vendorUserId) {
        ServiceListing listing = get(listingId);
        if (!listing.getVendorUserId().equals(vendorUserId)) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "Listing belongs to another vendor");
        }
        return listing;
    }

    private ServiceListing transitionTo(ServiceListing listing, ServiceListingStatus next,
                                        UUID changedBy, String reason) {
        ServiceListingStatus prev = listing.getStatus();
        listing.setStatus(next);
        listing.setStatusChangedAt(OffsetDateTime.now());
        listing.setStatusChangedBy(changedBy);
        listing.setRejectionReason(reason);
        ServiceListing saved = repo.save(listing);
        log.info("Service listing {} transitioned {} -> {} by {}",
                listing.getId(), prev, next, changedBy);
        if (saved instanceof CookAttributes cook) cookVendors.statusChanged(cook);
        publishLifecycleEvent(saved, prev, next);
        return saved;
    }

    /**
     * Publishes a Kafka event when a listing reaches a notable lifecycle state.
     * Consumers: notification-service (vendor email/SMS), search-service (index/de-index),
     * booking-service (validate available bookings on suspend).
     */
    private void publishLifecycleEvent(ServiceListing saved, ServiceListingStatus prev, ServiceListingStatus next) {
        String topic;
        switch (next) {
            case VERIFIED -> topic = (prev == ServiceListingStatus.PAUSED) ? "service.listing.resumed" : "service.listing.published";
            case SUSPENDED -> topic = "service.listing.suspended";
            case PAUSED -> topic = "service.listing.paused";
            case DRAFT -> {
                // DRAFT can be reached from PENDING_REVIEW (rejection) or SUSPENDED (admin restore).
                // Only the rejection path is interesting to subscribers (vendor notification).
                if (prev == ServiceListingStatus.PENDING_REVIEW) topic = "service.listing.rejected";
                else return;
            }
            case PENDING_REVIEW -> topic = "service.listing.submitted";
            default -> { return; }
        }

        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("id", saved.getId().toString());
            payload.put("vendorUserId", saved.getVendorUserId().toString());
            payload.put("serviceType", saved.getServiceType());
            payload.put("businessName", saved.getBusinessName());
            payload.put("vendorSlug", saved.getVendorSlug());
            payload.put("status", next.name());
            payload.put("previousStatus", prev.name());
            if (saved.getRejectionReason() != null) payload.put("reason", saved.getRejectionReason());
            payload.put("at", OffsetDateTime.now().toString());

            kafka.send(topic, saved.getId().toString(), objectMapper.writeValueAsString(payload));
        } catch (Exception e) {
            // Outbox already takes care of retries; this catch is just for serialization issues
            log.error("Failed to publish lifecycle event {} for listing {}: {}", topic, saved.getId(), e.getMessage());
        }
    }
}
