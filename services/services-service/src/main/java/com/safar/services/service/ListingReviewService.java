package com.safar.services.service;

import com.safar.services.dto.StorefrontReviewResponse;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.enums.ServiceListingStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.ServiceListingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * Vendor side of storefront reviews (their reviews + public replies) and the per-service-type
 * star averages shown on category pages. Customers write reviews via EventBookingService.rateEvent.
 */
@Service
@RequiredArgsConstructor
public class ListingReviewService {

    public static final int MAX_REPLY = 1000;

    /** A review as the vendor sees it: includes the booking id so they can reply. */
    public record VendorReview(UUID bookingId, UUID listingId, String businessName, String bookingRef,
                               StorefrontReviewResponse review) {}

    public record TypeRating(String serviceType, BigDecimal avgRating, int reviewCount, int vendorCount) {}

    private final ServiceListingRepository listingRepo;
    private final EventBookingRepository eventRepo;

    @Transactional(readOnly = true)
    public List<VendorReview> myReviews(UUID vendorUserId) {
        List<VendorReview> out = new ArrayList<>();
        for (ServiceListing l : listingRepo.findByVendorUserId(vendorUserId)) {
            for (EventBooking e : eventRepo.findReviewsForListing(l.getId())) {
                out.add(new VendorReview(e.getId(), l.getId(), l.getBusinessName(), e.getBookingRef(),
                        StorefrontReviewResponse.from(e)));
            }
        }
        out.sort(Comparator.comparing((VendorReview v) -> Objects.toString(v.review().date(), "")).reversed());
        return out;
    }

    /** Add, edit or (blank text) remove the vendor's public reply to a review on one of their listings. */
    @Transactional
    public StorefrontReviewResponse reply(UUID vendorUserId, UUID bookingId, String text) {
        String reply = text == null ? "" : text.trim();
        if (reply.length() > MAX_REPLY) {
            throw new IllegalArgumentException("Please keep the reply under " + MAX_REPLY + " characters");
        }
        EventBooking target = null;
        for (ServiceListing l : listingRepo.findByVendorUserId(vendorUserId)) {
            for (EventBooking e : eventRepo.findReviewsForListing(l.getId())) {
                if (e.getId().equals(bookingId)) { target = e; break; }
            }
            if (target != null) break;
        }
        if (target == null) {
            throw new IllegalArgumentException("Review not found on your listings");
        }
        target.setVendorReply(reply.isEmpty() ? null : reply);
        target.setVendorRepliedAt(reply.isEmpty() ? null : OffsetDateTime.now());
        return StorefrontReviewResponse.from(eventRepo.save(target));
    }

    /** Average stars per service type across VERIFIED listings, weighted by review count. */
    @Transactional(readOnly = true)
    public List<TypeRating> ratingsByType() {
        Map<String, double[]> acc = new TreeMap<>();   // type → [weighted sum, reviews, vendors]
        for (ServiceListing l : listingRepo.findByStatus(ServiceListingStatus.VERIFIED)) {
            double[] a = acc.computeIfAbsent(l.getServiceType(), k -> new double[3]);
            a[2]++;
            int n = l.getRatingCount() == null ? 0 : l.getRatingCount();
            if (n > 0 && l.getAvgRating() != null) {
                a[0] += l.getAvgRating().doubleValue() * n;
                a[1] += n;
            }
        }
        List<TypeRating> out = new ArrayList<>();
        acc.forEach((type, a) -> out.add(new TypeRating(type,
                a[1] > 0 ? BigDecimal.valueOf(a[0] / a[1]).setScale(1, RoundingMode.HALF_UP) : null,
                (int) a[1], (int) a[2])));
        return out;
    }
}
