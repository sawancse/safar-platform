package com.safar.services.repository;

import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.enums.ChefBookingStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface ChefBookingRepository extends JpaRepository<ChefBooking, UUID> {

    List<ChefBooking> findByCustomerId(UUID customerId);

    List<ChefBooking> findByChefId(UUID chefId);

    List<ChefBooking> findByChefIdAndServiceDate(UUID chefId, LocalDate serviceDate);

    List<ChefBooking> findByStatus(ChefBookingStatus status);

    /** Payment reconciler: unpaid advances / balances on recent bookings. */
    @org.springframework.data.jpa.repository.Query("""
        SELECT b FROM ChefBooking b
        WHERE b.createdAt > :since AND b.status <> com.safar.services.entity.enums.ChefBookingStatus.CANCELLED
          AND (b.status = com.safar.services.entity.enums.ChefBookingStatus.PENDING_PAYMENT
               OR (b.razorpayPaymentId IS NOT NULL AND b.balancePaidAt IS NULL AND b.balanceAmountPaise > 0))
        """)
    List<ChefBooking> findAwaitingPayment(@org.springframework.data.repository.query.Param("since") java.time.OffsetDateTime since);
}
