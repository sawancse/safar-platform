package com.safar.user.verification;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface IdVerificationCheckRepository extends JpaRepository<IdVerificationCheck, UUID> {
    long countByUserIdAndCheckTypeAndCreatedAtAfter(UUID userId, String checkType, OffsetDateTime after);
    List<IdVerificationCheck> findTop50ByUserIdOrderByCreatedAtDesc(UUID userId);
}
