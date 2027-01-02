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

    /** Has this customer paid this cook for an event that still stands and isn't long finished? */
    @Query("""
        SELECT COUNT(b) > 0 FROM EventBooking b
        WHERE b.chefId = :chefId AND b.customerId = :customerId
          AND (b.advanceRazorpayPaymentId IS NOT NULL OR b.advanceCashAt IS NOT NULL)
          AND b.status <> com.safar.services.entity.enums.EventBookingStatus.CANCELLED
          AND (b.completedAt IS NULL OR b.completedAt > :since)
        """)
    boolean existsPaidCookBooking(@Param("chefId") UUID chefId, @Param("customerId") UUID customerId,
                                  @Param("since") java.time.OffsetDateTime since);

    /** Reminder job: open requests, jobs in the next days, and jobs just finished with a balance due. */
    @Query("""
        SELECT e FROM EventBooking e
        WHERE (e.status IN (com.safar.services.entity.enums.EventBookingStatus.INQUIRY,
                            com.safar.services.entity.enums.EventBookingStatus.QUOTED,
                            com.safar.services.entity.enums.EventBookingStatus.CONFIRMED)
               AND (e.eventDate IS NULL OR e.eventDate >= :today))
           OR (e.status = com.safar.services.entity.enums.EventBookingStatus.ADVANCE_PAID
               AND e.eventDate BETWEEN :today AND :until)
           OR (e.status = com.safar.services.entity.enums.EventBookingStatus.COMPLETED
               AND e.balancePaidAt IS NULL AND e.completedAt > :completedAfter)
        """)
    List<EventBooking> findForReminders(@Param("today") LocalDate today, @Param("until") LocalDate until,
                                        @Param("completedAfter") java.time.OffsetDateTime completedAfter);

    /** Do these two people have a paid service or cook booking together that is still open for contact? */
    @Query(value = """
        SELECT EXISTS (
            SELECT 1 FROM chefs.event_bookings eb
            LEFT JOIN chefs.chef_profiles cp ON cp.id = eb.chef_id
            WHERE eb.customer_id IN (:a, :b) AND eb.status <> 'CANCELLED'
              AND (eb.advance_razorpay_payment_id IS NOT NULL OR eb.balance_razorpay_payment_id IS NOT NULL
                   OR eb.advance_cash_at IS NOT NULL OR eb.balance_cash_at IS NOT NULL)
              AND (eb.completed_at IS NULL OR eb.completed_at > :since)
              AND ((cp.user_id IN (:a, :b) AND cp.user_id <> eb.customer_id)
                   OR EXISTS (SELECT 1 FROM chefs.event_booking_vendor v
                              JOIN chefs.partner_vendors pv ON pv.id = v.vendor_id
                              WHERE v.event_booking_id = eb.id AND v.status <> 'CANCELLED'
                                AND pv.user_id IN (:a, :b) AND pv.user_id <> eb.customer_id))
        ) OR EXISTS (
            SELECT 1 FROM chefs.chef_bookings b JOIN chefs.chef_profiles cp ON cp.id = b.chef_id
            WHERE b.customer_id IN (:a, :b) AND cp.user_id IN (:a, :b) AND cp.user_id <> b.customer_id
              AND b.status <> 'CANCELLED'
              AND (b.razorpay_payment_id IS NOT NULL OR b.advance_cash_at IS NOT NULL OR b.balance_cash_at IS NOT NULL)
              AND (b.completed_at IS NULL OR b.completed_at > :since)
        )
        """, nativeQuery = true)
    boolean contactOpenBetween(@Param("a") UUID a, @Param("b") UUID b, @Param("since") java.time.OffsetDateTime since);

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
     * Cities arrive lowercased, under all their names (ServiceCoverage.cityNames). An empty cities list disables the city filter
     * (vendor serves everywhere).
     */
    @Query(value = """
        SELECT eb.* FROM chefs.event_bookings eb
        WHERE eb.chef_id IS NULL
          AND eb.status NOT IN ('CANCELLED', 'COMPLETED')
          AND (eb.event_date IS NULL OR eb.event_date >= (now() AT TIME ZONE 'Asia/Kolkata')::date)
          AND NOT EXISTS (
                SELECT 1 FROM chefs.event_booking_vendor v
                WHERE v.event_booking_id = eb.id
                  AND v.status <> 'CANCELLED'
          )
          AND eb.menu_description IS NOT NULL
          AND (eb.menu_description::jsonb ->> 'type') = ANY(CAST(:types AS text[]))
          AND (
                cardinality(CAST(:cities AS text[])) = 0
             OR LOWER(TRIM(eb.city)) = ANY(CAST(:cities AS text[]))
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

    /** Paid bookings still open although their service date has passed. */
    List<EventBooking> findByStatusInAndEventDateBefore(java.util.Collection<EventBookingStatus> statuses, LocalDate day);

    /** V40 — bookings whose refundable deposit still needs attention. */
    List<EventBooking> findByDepositStatusIn(java.util.Collection<String> statuses);

    /** 1 for the one caller that moves the deposit on; 0 when someone else was first. Stops a double refund. */
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @Query("update EventBooking e set e.depositStatus = :to where e.id = :id and e.depositStatus = :from")
    int moveDeposit(UUID id, String from, String to);

    /** 1 for the one caller that closes the job; 0 when it was already closed or cancelled. */
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update EventBooking e set e.status = com.safar.services.entity.enums.EventBookingStatus.COMPLETED, e.completedAt = :now, e.updatedAt = :now
        where e.id = :id and e.status in (com.safar.services.entity.enums.EventBookingStatus.ADVANCE_PAID,
                                          com.safar.services.entity.enums.EventBookingStatus.IN_PROGRESS)
        """)
    int finish(UUID id, java.time.OffsetDateTime now);

    /**
     * Open rentals with nothing left to do: the vendor recorded the return, any damage claim is settled and the
     * balance is paid. Not those whose deposit went back only because the vendor never answered.
     */
    @Query("""
        select e.id from EventBooking e
        where e.status in (com.safar.services.entity.enums.EventBookingStatus.ADVANCE_PAID,
                           com.safar.services.entity.enums.EventBookingStatus.IN_PROGRESS)
          and e.depositPaise > 0 and e.depositReturnedAt is not null
          and e.depositStatus in ('REFUND_REQUESTED', 'REFUND_FAILED', 'REFUNDED', 'KEPT')
          and (e.balancePaidAt is not null or coalesce(e.balanceAmountPaise, 0) = 0)
          and (e.depositKeptReason is null or e.depositKeptReason not like concat(:autoRefund, '%'))
        """)
    List<UUID> findFinishedRentals(String autoRefund);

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

    /** Payment reconciler: cancelled bookings a late payment could still arrive for. */
    @Query("""
        SELECT e FROM EventBooking e
        WHERE e.status = com.safar.services.entity.enums.EventBookingStatus.CANCELLED AND e.cancelledAt > :since
          AND (e.advanceRazorpayPaymentId IS NULL OR e.balanceRazorpayPaymentId IS NULL)
        """)
    List<EventBooking> findCancelledSince(@Param("since") java.time.OffsetDateTime since);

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
