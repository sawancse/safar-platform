package com.safar.services.repository;

import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EventBookingVendorRepository extends JpaRepository<EventBookingVendor, UUID> {

    List<EventBookingVendor> findByEventBookingIdOrderByCreatedAtDesc(UUID eventBookingId);

    Optional<EventBookingVendor> findFirstByEventBookingIdAndStatusNot(UUID eventBookingId,
                                                                      VendorAssignmentStatus excludedStatus);

    List<EventBookingVendor> findByVendorIdOrderByCreatedAtDesc(UUID vendorId);

    long countByVendorIdAndStatus(UUID vendorId, VendorAssignmentStatus status);

    /** STOREFRONT assignments still waiting for the vendor past their respond-by deadline. */
    List<EventBookingVendor> findByStatusAndSourceAndRespondByBefore(VendorAssignmentStatus status,
                                                                     String source,
                                                                     java.time.OffsetDateTime cutoff);

    /** Assignments the vendor can still answer. */
    List<EventBookingVendor> findByStatusAndRespondByAfter(VendorAssignmentStatus status, java.time.OffsetDateTime now);

    List<EventBookingVendor> findByEventBookingIdAndStatusAndSource(UUID eventBookingId,
                                                                    VendorAssignmentStatus status,
                                                                    String source);
}
