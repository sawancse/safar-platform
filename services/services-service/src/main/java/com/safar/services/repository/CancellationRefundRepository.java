package com.safar.services.repository;

import com.safar.services.entity.CancellationRefund;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CancellationRefundRepository extends JpaRepository<CancellationRefund, UUID> {
    Optional<CancellationRefund> findByBookingIdAndKind(UUID bookingId, String kind);
    List<CancellationRefund> findByBookingId(UUID bookingId);
    List<CancellationRefund> findTop200ByOrderByRequestedAtDesc();
    List<CancellationRefund> findByStatusIn(Collection<String> statuses);
}
