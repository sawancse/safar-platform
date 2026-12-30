package com.safar.services.service;

import com.safar.services.dto.AssignVendorRequest;
import com.safar.services.dto.MarkVendorPayoutRequest;
import com.safar.services.dto.VendorAssignmentResponse;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.PartnerVendorRepository;
import com.safar.services.repository.ServiceListingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class EventBookingVendorService {

    private final EventBookingVendorRepository assignmentRepo;
    private final PartnerVendorRepository vendorRepo;
    private final EventBookingRepository bookingRepo;
    private final PartnerVendorService vendorService;
    private final VendorAssignmentNotifier notifier;
    private final ServiceListingRepository serviceListingRepo;
    private final VendorRewardService rewards;
    private final VendorJobLinkService jobLinks;
    private final CookHomeJobs homeJobs;
    private final VendorCommission commission;

    @Transactional(readOnly = true)
    public List<VendorAssignmentResponse> listForBooking(UUID bookingId) {
        return assignmentRepo.findByEventBookingIdOrderByCreatedAtDesc(bookingId).stream()
                .map(a -> VendorAssignmentResponse.from(a, vendorRepo.findById(a.getVendorId()).orElse(null)))
                .toList();
    }

    @Transactional(readOnly = true)
    public VendorAssignmentResponse activeForBooking(UUID bookingId) {
        EventBookingVendor a = assignmentRepo
                .findFirstByEventBookingIdAndStatusNot(bookingId, VendorAssignmentStatus.CANCELLED)
                .orElse(null);
        if (a == null) return null;
        PartnerVendor v = vendorRepo.findById(a.getVendorId()).orElse(null);
        String slug = null, city = null;
        if (v != null && v.getServiceListingId() != null) {
            ServiceListing sl = serviceListingRepo.findById(v.getServiceListingId()).orElse(null);
            if (sl != null) { slug = sl.getVendorSlug(); city = sl.getHomeCity(); }
        }
        return VendorAssignmentResponse.from(a, v, slug, city);
    }

    /** Who has which job, for the admin list: one call instead of one per booking. */
    @Transactional(readOnly = true)
    public List<VendorAssignmentResponse> allActive() {
        List<EventBookingVendor> jobs = assignmentRepo.findByStatusNot(VendorAssignmentStatus.CANCELLED);
        java.util.Map<UUID, PartnerVendor> byId = new java.util.HashMap<>();
        vendorRepo.findAllById(jobs.stream().map(EventBookingVendor::getVendorId).distinct().toList())
                .forEach(v -> byId.put(v.getId(), v));
        return jobs.stream().map(a -> VendorAssignmentResponse.from(a, byId.get(a.getVendorId()), null, null)).toList();
    }

    @Transactional
    public VendorAssignmentResponse assign(UUID bookingId, AssignVendorRequest req) {
        EventBooking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found: " + bookingId));
        PartnerVendor vendor = vendorRepo.findById(req.vendorId())
                .orElseThrow(() -> new IllegalArgumentException("Vendor not found: " + req.vendorId()));
        if (Boolean.FALSE.equals(vendor.getActive())) {
            throw new IllegalStateException("Vendor is inactive");
        }
        if (vendor.getServiceType() == com.safar.services.entity.enums.VendorServiceType.COOK) {
            // That way also sets the price per plate and the name the customer sees
            throw new IllegalStateException("Use Assign Cook to give this event to a cook");
        }

        // Block double-assignment unless prior was cancelled.
        assignmentRepo.findFirstByEventBookingIdAndStatusNot(bookingId, VendorAssignmentStatus.CANCELLED)
                .ifPresent(existing -> {
                    throw new IllegalStateException("Booking already has an active vendor assignment: " + existing.getId());
                });

        commission.given(booking, vendor);
        long payout = req.payoutPaise() != null
                ? req.payoutPaise()
                : VendorPayout.defaultFor(booking);

        EventBookingVendor a = EventBookingVendor.builder()
                .eventBookingId(bookingId)
                .vendorId(vendor.getId())
                .status(VendorAssignmentStatus.ASSIGNED)
                .assignedAt(OffsetDateTime.now())
                .payoutPaise(payout)
                .payoutStatus("PENDING")
                .adminNotes(req.adminNotes())
                .build();
        a = assignmentRepo.saveAndFlush(a);   // a database refusal must come before the vendor is told

        notifier.publishAssigned(a, vendor, booking, jobLinks.linkFor(a, booking, vendor).orElse(null));

        return VendorAssignmentResponse.from(a, vendor);
    }

    @Transactional
    public VendorAssignmentResponse confirm(UUID bookingId, UUID assignmentId) {
        EventBookingVendor a = loadActive(bookingId, assignmentId);
        if (a.getStatus() != VendorAssignmentStatus.ASSIGNED) {
            throw new IllegalStateException("This job is not waiting for the vendor's answer any more. Refresh the page.");
        }
        a.setStatus(VendorAssignmentStatus.CONFIRMED);
        a.setConfirmedAt(OffsetDateTime.now());
        a = assignmentRepo.save(a);
        homeJobs.accepted(bookingId);   // cook-at-home: the customer gets the start code now
        return VendorAssignmentResponse.from(a, vendorRepo.findById(a.getVendorId()).orElse(null));
    }

    @Transactional
    public VendorAssignmentResponse markDelivered(UUID bookingId, UUID assignmentId) {
        EventBookingVendor loaded = loadActive(bookingId, assignmentId);
        loaded.setStatus(VendorAssignmentStatus.DELIVERED);
        loaded.setDeliveredAt(OffsetDateTime.now());
        final EventBookingVendor a = assignmentRepo.save(loaded);

        vendorService.incrementJobsCompleted(a.getVendorId());

        // Mirror customer's existing event rating onto the vendor, if present.
        bookingRepo.findById(bookingId).ifPresent(b -> {
            if (b.getRatingGiven() != null) {
                vendorService.bumpRating(a.getVendorId(), b.getRatingGiven());
            }
        });

        return VendorAssignmentResponse.from(a, vendorRepo.findById(a.getVendorId()).orElse(null));
    }

    @Transactional
    public VendorAssignmentResponse cancel(UUID bookingId, UUID assignmentId, String reason) {
        EventBookingVendor a = loadActive(bookingId, assignmentId);
        a.setStatus(VendorAssignmentStatus.CANCELLED);
        a.setCancelledAt(OffsetDateTime.now());
        a.setCancelReason(reason);
        a = assignmentRepo.save(a);
        PartnerVendor vendor = vendorRepo.findById(a.getVendorId()).orElse(null);
        bookingRepo.findById(bookingId).ifPresentOrElse(b -> {
            if (CookVendorService.removeCook(b, vendor)) bookingRepo.save(b);
        }, () -> homeJobs.release(bookingId));
        commission.takenBack(bookingId);
        return VendorAssignmentResponse.from(a, vendor);
    }

    @Transactional
    public VendorAssignmentResponse markPaid(UUID bookingId, UUID assignmentId, MarkVendorPayoutRequest req) {
        EventBookingVendor a = loadActive(bookingId, assignmentId);
        if (a.getStatus() != VendorAssignmentStatus.DELIVERED) {
            throw new IllegalStateException("Mark delivered before recording payout");
        }
        if (req.payoutPaise() != null) a.setPayoutPaise(req.payoutPaise());
        a.setPayoutRef(req.payoutRef());
        if (req.rewardPaise() != null && req.rewardPaise() != 0) {
            long job = a.getPayoutPaise() == null ? 0 : a.getPayoutPaise();
            if (job + req.rewardPaise() < 0) throw new IllegalStateException("This payout is too small to take back the reward");
            UUID vendorUserId = vendorRepo.findById(a.getVendorId()).map(PartnerVendor::getUserId)
                    .orElseThrow(() -> new IllegalStateException("This vendor has no account, so no reward to pay"));
            rewards.settle(vendorUserId, req.rewardPaise(), req.payoutRef());
        }
        a.setPayoutStatus("PAID");
        a.setPayoutAt(OffsetDateTime.now());
        a = assignmentRepo.save(a);
        return VendorAssignmentResponse.from(a, vendorRepo.findById(a.getVendorId()).orElse(null));
    }

    private EventBookingVendor loadActive(UUID bookingId, UUID assignmentId) {
        EventBookingVendor a = assignmentRepo.findById(assignmentId)
                .orElseThrow(() -> new IllegalArgumentException("Assignment not found: " + assignmentId));
        if (!bookingId.equals(a.getEventBookingId())) {
            throw new IllegalArgumentException("Assignment does not belong to booking: " + bookingId);
        }
        return a;
    }
}
