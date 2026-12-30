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

    List<EventBookingVendor> findByStatusNot(VendorAssignmentStatus excludedStatus);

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

    Optional<EventBookingVendor> findByJobToken(String jobToken);

    /** The vendor says yes. One statement, so it can't undo a change our team makes at the same moment. */
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true, clearAutomatically = true)
    @org.springframework.data.jpa.repository.Query("""
        UPDATE EventBookingVendor v SET v.status = com.safar.services.entity.enums.VendorAssignmentStatus.CONFIRMED,
               v.confirmedAt = :now, v.updatedAt = :now
        WHERE v.id = :id AND v.status = com.safar.services.entity.enums.VendorAssignmentStatus.ASSIGNED
        """)
    int accept(@org.springframework.data.repository.query.Param("id") UUID id,
               @org.springframework.data.repository.query.Param("now") java.time.OffsetDateTime now);

    /** The vendor can't do it: the job is free for someone else. */
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true, clearAutomatically = true)
    @org.springframework.data.jpa.repository.Query("""
        UPDATE EventBookingVendor v SET v.status = com.safar.services.entity.enums.VendorAssignmentStatus.CANCELLED,
               v.cancelledAt = :now, v.cancelReason = :reason, v.updatedAt = :now
        WHERE v.id = :id AND v.status IN (com.safar.services.entity.enums.VendorAssignmentStatus.ASSIGNED,
                                          com.safar.services.entity.enums.VendorAssignmentStatus.CONFIRMED)
        """)
    int decline(@org.springframework.data.repository.query.Param("id") UUID id,
                @org.springframework.data.repository.query.Param("reason") String reason,
                @org.springframework.data.repository.query.Param("now") java.time.OffsetDateTime now);

    /** Takes one try at the start code; 0 when none are left. One statement, so parallel tries can't slip through. */
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("""
        UPDATE EventBookingVendor v SET v.jobCodeAttempts = v.jobCodeAttempts + 1
        WHERE v.id = :id AND v.jobCodeAttempts < :max
        """)
    int useCodeAttempt(@org.springframework.data.repository.query.Param("id") UUID id,
                       @org.springframework.data.repository.query.Param("max") int max);
}
