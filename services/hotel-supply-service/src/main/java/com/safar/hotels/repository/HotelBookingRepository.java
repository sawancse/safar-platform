package com.safar.hotels.repository;

import com.safar.hotels.entity.HotelBooking;
import com.safar.hotels.entity.HotelBookingStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface HotelBookingRepository extends JpaRepository<HotelBooking, UUID> {

    Page<HotelBooking> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    Page<HotelBooking> findByStatusOrderByCreatedAtDesc(HotelBookingStatus status, Pageable pageable);

    Page<HotelBooking> findAllByOrderByCreatedAtDesc(Pageable pageable);

    List<HotelBooking> findByStatusInAndPriceExpiresAtBefore(Collection<HotelBookingStatus> statuses, Instant before);

    List<HotelBooking> findByStatusInAndRazorpayOrderIdIsNotNullAndRazorpayPaymentIdIsNullAndPriceExpiresAtBetween(
            Collection<HotelBookingStatus> statuses, Instant from, Instant to);

    boolean existsByBookingRef(String bookingRef);
}
