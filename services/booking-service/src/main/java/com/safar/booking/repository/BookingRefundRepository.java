package com.safar.booking.repository;

import com.safar.booking.entity.BookingRefund;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BookingRefundRepository extends JpaRepository<BookingRefund, UUID> {
    Optional<BookingRefund> findByBookingId(UUID bookingId);
    List<BookingRefund> findTop200ByOrderByRequestedAtDesc();
    List<BookingRefund> findByStatusIn(Collection<String> statuses);
}
