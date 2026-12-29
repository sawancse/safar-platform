package com.safar.services.repository;

import com.safar.services.entity.RentalCheck;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface RentalCheckRepository extends JpaRepository<RentalCheck, UUID> {

    List<RentalCheck> findByClaimStatusIsNotNullOrderByClaimedAtDesc();

    List<RentalCheck> findByClaimStatusAndAnswerByBefore(String claimStatus, OffsetDateTime time);

    /** 1 for the caller that closed the waiting time; 0 when the customer answered or another copy was first. */
    @Transactional
    @Modifying
    @Query("update RentalCheck c set c.claimStatus = 'NO_ANSWER' where c.eventBookingId = :id and c.claimStatus = 'WAITING'")
    int closeUnanswered(UUID id);
}
