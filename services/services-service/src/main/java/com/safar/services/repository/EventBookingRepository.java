package com.safar.services.repository;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.EventBookingStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface EventBookingRepository extends JpaRepository<EventBooking, UUID> {

    List<EventBooking> findByCustomerId(UUID customerId);

    List<EventBooking> findByChefId(UUID chefId);

    List<EventBooking> findByStatus(EventBookingStatus status);

    /** Has this customer paid this cook for an event that still stands? */
    @Query("""
        SELECT COUNT(b) > 0 FROM EventBooking b
        WHERE b.chefId = :chefId AND b.customerId = :customerId
          AND b.advanceRazorpayPaymentId IS NOT NULL
          AND b.status <> com.safar.services.entity.enums.EventBookingStatus.CANCELLED
        """)
    boolean existsPaidCookBooking(@Param("chefId") UUID chefId, @Param("customerId") UUID customerId);

    List<EventBooking> findByChefIdAndEventDate(UUID chefId, LocalDate eventDate);

    /**
     * V28 — bookings assigned to the given vendor's PartnerVendor row(s).
     * Resolves vendor via partner_vendors.user_id (set on auto-stub at
     * ServiceListing approve time). Returns newest first.
     */
    @Query(value = """
        SELECT eb.* FROM chefs.event_bookings eb
        JOIN chefs.event_booking_vendor v ON v.event_booking_id = eb.id
        JOIN chefs.partner_vendors pv     ON pv.id = v.vendor_id
        WHERE pv.user_id = :userId
          AND v.status <> 'CANCELLED'      -- declined / released / reassigned rows drop off
        ORDER BY eb.created_at DESC
        """, nativeQuery = true)
    List<EventBooking> findAssignedToVendorUser(@Param("userId") UUID userId);

    /**
     * V28 — open inquiries the given vendor could claim. Filters:
     *   - no chef assigned (chef_id NULL)
     *   - no live (non-CANCELLED) vendor row attached
     *   - menu_description JSON's `type` field matches one of the supplied
     *     vendor service-types (e.g. PANDIT_PUJA, DESIGNER_CAKE)
     *   - city matches (vendor's serving cities) OR vendor accepts everywhere
     *
     * Cities arrive lowercased. An empty cities list disables the city filter
     * (vendor serves everywhere).
     */
    @Query(value = """
        SELECT eb.* FROM chefs.event_bookings eb
        WHERE eb.chef_id IS NULL
          AND eb.status NOT IN ('CANCELLED', 'COMPLETED')
          AND NOT EXISTS (
                SELECT 1 FROM chefs.event_booking_vendor v
                WHERE v.event_booking_id = eb.id
                  AND v.status <> 'CANCELLED'
          )
          AND eb.menu_description IS NOT NULL
          AND (eb.menu_description::jsonb ->> 'type') = ANY(CAST(:types AS text[]))
          AND (
                cardinality(CAST(:cities AS text[])) = 0
             OR LOWER(eb.city) = ANY(CAST(:cities AS text[]))
          )
        ORDER BY eb.event_date ASC NULLS LAST, eb.created_at DESC
        """, nativeQuery = true)
    List<EventBooking> findOpenInquiries(@Param("types") String[] types,
                                          @Param("cities") String[] cities);

    /** Driver partner trips whose settlement refund is still REQUESTED (no answer yet) or FAILED. */
    // CASE guards the jsonb cast: only rows that are our own driver-trip JSON get parsed.
    @Query(value = """
        SELECT * FROM chefs.event_bookings eb
        WHERE (CASE WHEN eb.menu_description LIKE '{%partnerQuote%refund%'
                    THEN eb.menu_description::jsonb -> 'settlement' -> 'refund' ->> 'status'
               END) IN ('REQUESTED', 'FAILED')
        """, nativeQuery = true)
    List<EventBooking> findDriverTripsWithOpenRefund();

    /** V40 — bookings whose refundable deposit still needs attention. */
    List<EventBooking> findByDepositStatusIn(java.util.Collection<String> statuses);

    /** Payment reconciler: CONFIRMED awaiting the advance, or advance paid with a balance still due. */
    @Query("""
        SELECT e FROM EventBooking e
        WHERE e.createdAt > :since
          AND ((e.status = com.safar.services.entity.enums.EventBookingStatus.CONFIRMED AND e.advanceRazorpayPaymentId IS NULL)
               OR (e.status IN (com.safar.services.entity.enums.EventBookingStatus.ADVANCE_PAID,
                                com.safar.services.entity.enums.EventBookingStatus.IN_PROGRESS,
                                com.safar.services.entity.enums.EventBookingStatus.COMPLETED)
                   AND e.balancePaidAt IS NULL AND e.balanceAmountPaise > 0))
        """)
    List<EventBooking> findAwaitingPayment(@Param("since") java.time.OffsetDateTime since);

    /**
     * Backfill query — bookings past the CONFIRMED gate that are missing the
     * start-job OTP. Used at startup to repair legacy rows so the customer's
     * OTP tab always has something to share with the partner.
     */
    @Query(value = """
        SELECT * FROM chefs.event_bookings
        WHERE start_job_otp IS NULL
          AND status IN ('CONFIRMED', 'ADVANCE_PAID', 'IN_PROGRESS')
        """, nativeQuery = true)
    List<EventBooking> findMissingStartJobOtp();

    /**
     * Public storefront reviews for a service listing: rated bookings whose
     * active (non-cancelled) vendor assignment belongs to a PartnerVendor
     * linked to this listing. Newest first.
     */
    @Query(value = """
        SELECT eb.* FROM chefs.event_bookings eb
        JOIN chefs.event_booking_vendor v ON v.event_booking_id = eb.id AND v.status <> 'CANCELLED'
        JOIN chefs.partner_vendors pv     ON pv.id = v.vendor_id
        WHERE pv.service_listing_id = :listingId
          AND eb.rating_given IS NOT NULL
          AND eb.status <> 'CANCELLED'
        ORDER BY eb.created_at DESC
        """, nativeQuery = true)
    List<EventBooking> findReviewsForListing(@Param("listingId") UUID listingId);

    /** Venue requests the venue accepted (date held) whose advance is still unpaid after the hold window. */
    // CASE guards the jsonb cast: only rows that look like our own venue JSON get parsed.
    @Query(value = """
        SELECT * FROM chefs.event_bookings eb
        WHERE eb.status = 'CONFIRMED'
          AND eb.advance_razorpay_payment_id IS NULL
          AND eb.service_listing_id IS NOT NULL
          AND eb.confirmed_at < :before
          AND (CASE WHEN eb.menu_description LIKE '%"VENUE"%'
                    THEN eb.menu_description::jsonb ->> 'type' END) = 'VENUE'
        """, nativeQuery = true)
    List<EventBooking> findUnpaidVenueHolds(@Param("before") java.time.OffsetDateTime before);

    /** Bookings still waiting on the vendor or on the advance whose service date is today or earlier. */
    @Query("""
        SELECT e FROM EventBooking e
        WHERE e.status IN :statuses
          AND e.advanceRazorpayPaymentId IS NULL
          AND e.eventDate <= :lastDate
        """)
    List<EventBooking> findUnpaidDueBy(@Param("statuses") java.util.Collection<EventBookingStatus> statuses,
                                       @Param("lastDate") LocalDate lastDate);
}
