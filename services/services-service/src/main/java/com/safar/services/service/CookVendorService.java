package com.safar.services.service;

import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.ChefProfile;
import com.safar.services.entity.CookAttributes;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.enums.ChefType;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.entity.enums.VendorServiceType;
import com.safar.services.entity.enums.VerificationStatus;
import com.safar.services.repository.ChefProfileRepository;
import com.safar.services.repository.EventBookingStaffRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.PartnerVendorRepository;
import com.safar.services.repository.ServiceListingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Makes a cook a vendor like the others. Cooks keep their page (chef_profiles), where customers find and
 * book them; this keeps it in step with the vendor listing, and gives an event's cook a normal vendor
 * assignment, so the job link, accept buttons and payout work the same way.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CookVendorService {

    private final ChefProfileRepository cooks;
    private final PartnerVendorRepository vendors;
    private final ServiceListingRepository listings;
    private final EventBookingVendorRepository assignments;
    private final VendorAssignmentNotifier notifier;
    private final VendorJobLinkService jobLinks;
    private final UserClient users;
    private final EventBookingStaffRepository eventTeam;
    private final VendorCommission commission;

    // ── Listing → cook page ───────────────────────────────────

    /** One cook page per account, so one cook listing too. */
    @Transactional(readOnly = true)
    public void requireNoOtherListing(UUID vendorUserId) {
        if (listingOf(vendorUserId) != null) {
            throw new IllegalArgumentException("You already have a cook listing. Open it from your vendor dashboard.");
        }
    }

    /** Our team approved the listing: the cook's page goes live, with what the cook filled in. */
    @Transactional
    public void approved(CookAttributes l) {
        ChefProfile p = cooks.findByUserId(l.getVendorUserId()).orElse(null);
        if (p == null) {
            p = ChefProfile.builder().userId(l.getVendorUserId()).build();
            UserClient.UserInfo user = users.getUser(l.getVendorUserId());
            if (user != null) {
                // The phone is unique among cooks: a number that is already taken must not block the approval
                if (user.hasPhone() && cooks.findByPhone(user.phone()).isEmpty()) p.setPhone(user.phone());
                if (user.hasEmail()) p.setEmail(user.email());
            }
        }
        copyToPage(l, p);
        p.setVerificationStatus(VerificationStatus.VERIFIED);
        p.setVerified(true);
        p.setAvailable(true);
        p.setFoodSafetyCertificate(true);   // FSSAI is required for this type (KycGatesConfig)
        p = cooks.save(p);
        l.setChefProfileId(p.getId());
        listings.save(l);
        log.info("Cook page {} is live for listing {}", p.getId(), l.getId());
    }

    /** The cook changed a live listing. */
    @Transactional
    public void listingChanged(CookAttributes l) {
        if (l.getChefProfileId() == null) return;
        cooks.findById(l.getChefProfileId()).ifPresent(p -> {
            copyToPage(l, p);
            cooks.save(p);
        });
    }

    /** Paused, resumed or suspended: the cook's page follows. */
    @Transactional
    public void statusChanged(CookAttributes l) {
        if (l.getChefProfileId() == null) return;
        cooks.findById(l.getChefProfileId()).ifPresent(p -> {
            switch (l.getStatus()) {
                case VERIFIED -> p.setAvailable(p.getVerificationStatus() != VerificationStatus.SUSPENDED);
                case PAUSED -> p.setAvailable(false);
                case SUSPENDED -> {
                    p.setAvailable(false);
                    p.setVerificationStatus(VerificationStatus.SUSPENDED);
                }
                default -> { }   // draft or in review: approval decides
            }
            cooks.save(p);
        });
    }

    /** The cook edited the page itself: the listing must not bring old prices back later. */
    @Transactional
    public void pageChanged(ChefProfile p) {
        if (!(listingOf(p.getUserId()) instanceof CookAttributes l) || !p.getId().equals(l.getChefProfileId())) return;
        l.setChefType(p.getChefType() == null ? null : p.getChefType().name());
        l.setCuisines(split(p.getCuisines()));
        l.setSpecialties(p.getSpecialties());
        l.setLocalities(p.getLocalities());
        l.setLanguages(p.getLanguages());
        l.setExperienceYears(p.getExperienceYears());
        l.setDailyRateRupees(rupees(p.getDailyRatePaise()));
        l.setMonthlyRateRupees(rupees(p.getMonthlyRatePaise()));
        l.setEventPlateRupees(rupees(p.getEventMinPlatePaise()));
        l.setEventMinPax(p.getEventMinPax());
        l.setEventMaxPax(p.getEventMaxPax());
        l.setAboutMd(p.getBio());
        listings.save(l);
    }

    private static void copyToPage(CookAttributes l, ChefProfile p) {
        p.setName(l.getBusinessName());
        p.setChefType(l.getChefType() == null || l.getChefType().isBlank() ? ChefType.DOMESTIC : ChefType.valueOf(l.getChefType()));
        // Only what is filled in: an empty field must not wipe what the page already says
        if (l.getAboutMd() != null) p.setBio(l.getAboutMd());
        if (l.getHeroImageUrl() != null && p.getProfilePhotoUrl() == null) p.setProfilePhotoUrl(l.getHeroImageUrl());
        if (l.getHomeCity() != null) p.setCity(l.getHomeCity());
        if (l.getHomePincode() != null) p.setPincode(l.getHomePincode());
        if (l.getCuisines() != null) p.setCuisines(String.join(",", l.getCuisines()));
        if (l.getSpecialties() != null) p.setSpecialties(l.getSpecialties());
        if (l.getLocalities() != null) p.setLocalities(l.getLocalities());
        if (l.getLanguages() != null) p.setLanguages(l.getLanguages());
        if (l.getExperienceYears() != null) p.setExperienceYears(l.getExperienceYears());
        if (l.getDailyRateRupees() != null) p.setDailyRatePaise(l.getDailyRateRupees() * 100L);
        if (l.getMonthlyRateRupees() != null) p.setMonthlyRatePaise(l.getMonthlyRateRupees() * 100L);
        if (l.getEventPlateRupees() != null) p.setEventMinPlatePaise(l.getEventPlateRupees() * 100L);
        if (l.getEventMinPax() != null) p.setEventMinPax(l.getEventMinPax());
        if (l.getEventMaxPax() != null) p.setEventMaxPax(l.getEventMaxPax());
    }

    // ── Event → vendor assignment ─────────────────────────────

    /** The cook's row in the vendor directory. Cooks from before V66 get one here. */
    @Transactional
    public PartnerVendor vendorOf(ChefProfile cook) {
        return vendors.findAllByUserId(cook.getUserId()).stream()
                .filter(v -> v.getServiceType() == VendorServiceType.COOK).findFirst()
                .orElseGet(() -> vendors.save(PartnerVendor.builder()
                        .serviceType(VendorServiceType.COOK)
                        .businessName(cook.getName())
                        .userId(cook.getUserId())
                        .phone(cook.getPhone())
                        .email(cook.getEmail())
                        .serviceCities(cook.getCity() == null || cook.getCity().isBlank()
                                ? new String[0] : new String[]{cook.getCity().trim().toLowerCase()})
                        .kycStatus(cook.getVerificationStatus() == VerificationStatus.VERIFIED ? "VERIFIED" : "PENDING")
                        .active(true)
                        .build()));
    }

    /**
     * Our team gave the event to this cook: a normal vendor assignment replaces the previous cook's.
     * The cook is told and answers on the job link.
     */
    @Transactional
    public void assignedByTeam(EventBooking b, ChefProfile cook) {
        if (b.getStatus() == EventBookingStatus.CANCELLED || b.getStatus() == EventBookingStatus.COMPLETED) return;
        PartnerVendor vendor = vendorOf(cook);
        EventBookingVendor now = active(b);
        if (now != null && now.getVendorId().equals(vendor.getId())) return;
        if (now != null) {
            if (now.getStatus() == VendorAssignmentStatus.DELIVERED) {
                throw new IllegalStateException("This job is already marked delivered, so the cook can't be changed");
            }
            now.setStatus(VendorAssignmentStatus.CANCELLED);
            now.setCancelledAt(OffsetDateTime.now());
            now.setCancelReason("Reassigned by admin");
            assignments.saveAndFlush(now);   // only one active row per booking: this must reach the database first
        }
        eventTeam.deleteByBookingId(b.getId());   // the previous cook's people don't come with a new cook
        EventBookingVendor a = create(b, vendor, VendorAssignmentStatus.ASSIGNED);
        notifier.publishAssigned(a, vendor, b, jobLinks.linkFor(a, b, vendor).orElse(null));
    }

    /** The advance is paid on an event whose cook sent the price: that cook has already said yes. */
    @Transactional
    public void advancePaid(EventBooking b) {
        if (b.getChefId() == null || active(b) != null) return;
        cooks.findById(b.getChefId()).ifPresent(cook -> create(b, vendorOf(cook), VendorAssignmentStatus.CONFIRMED));
    }

    // ── Cook-at-home booking → the same vendor assignment ─────

    /** The cook said yes in the dashboard or app. */
    @Transactional
    public void homeConfirmed(ChefBooking b, ChefProfile cook) {
        EventBookingVendor a = active(b.getId());
        if (a == null) {
            create(CookHomeJobs.asEvent(b), vendorOf(cook), VendorAssignmentStatus.CONFIRMED);
        } else if (a.getStatus() == VendorAssignmentStatus.ASSIGNED) {
            a.setStatus(VendorAssignmentStatus.CONFIRMED);
            a.setConfirmedAt(OffsetDateTime.now());
            assignments.save(a);
        }
    }

    /** The meal is cooked: the payout can now be recorded. */
    @Transactional
    public void homeDone(ChefBooking b) {
        if (b.getChefId() == null || b.getPaymentStatus() == null || "UNPAID".equals(b.getPaymentStatus())) return;
        PartnerVendor vendor = cooks.findById(b.getChefId()).map(this::vendorOf).orElse(null);
        if (vendor == null) return;
        EventBookingVendor a = active(b.getId());
        if (a == null) a = create(CookHomeJobs.asEvent(b), vendor, VendorAssignmentStatus.CONFIRMED);
        if (a.getStatus() == VendorAssignmentStatus.DELIVERED) return;
        a.setStatus(VendorAssignmentStatus.DELIVERED);
        a.setDeliveredAt(OffsetDateTime.now());
        assignments.save(a);
        vendor.setJobsCompleted((vendor.getJobsCompleted() == null ? 0 : vendor.getJobsCompleted()) + 1);
        vendors.save(vendor);
    }

    @Transactional
    public void homeCancelled(ChefBooking b, String reason) {
        EventBookingVendor a = active(b.getId());
        if (a == null || a.getStatus() == VendorAssignmentStatus.DELIVERED) return;
        a.setStatus(VendorAssignmentStatus.CANCELLED);
        a.setCancelledAt(OffsetDateTime.now());
        a.setCancelReason(reason == null ? "Booking cancelled" : reason);
        assignments.save(a);
    }

    /** The customer changed the booking before the cook answered. */
    @Transactional
    public void homePriceChanged(ChefBooking b, long payoutBefore) {
        VendorPayout.priceChanged(assignments, CookHomeJobs.asEvent(b), payoutBefore, false);
    }

    private EventBookingVendor create(EventBooking b, PartnerVendor vendor, VendorAssignmentStatus status) {
        commission.given(b, vendor);
        OffsetDateTime now = OffsetDateTime.now();
        return assignments.saveAndFlush(EventBookingVendor.builder()
                .eventBookingId(b.getId()).vendorId(vendor.getId()).status(status)
                .assignedAt(now).confirmedAt(status == VendorAssignmentStatus.CONFIRMED ? now : null)
                .payoutPaise(VendorPayout.defaultFor(b)).payoutStatus("PENDING").build());
    }

    private EventBookingVendor active(EventBooking b) {
        return active(b.getId());
    }

    private EventBookingVendor active(UUID bookingId) {
        return assignments.findFirstByEventBookingIdAndStatusNot(bookingId, VendorAssignmentStatus.CANCELLED).orElse(null);
    }

    /** The cook is off the job: the customer must not keep seeing that name. True when the booking changed. */
    static boolean removeCook(EventBooking b, PartnerVendor vendor) {
        if (vendor == null || vendor.getServiceType() != VendorServiceType.COOK || b.getChefId() == null) return false;
        b.setChefId(null);
        b.setChefName(null);
        return true;
    }

    private ServiceListing listingOf(UUID userId) {
        return listings.findByVendorUserId(userId).stream()
                .filter(CookAttributes.class::isInstance).findFirst().orElse(null);
    }

    private static List<String> split(String s) {
        return s == null ? null : Arrays.stream(s.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    private static Integer rupees(Long paise) { return paise == null ? null : (int) (paise / 100); }
}
