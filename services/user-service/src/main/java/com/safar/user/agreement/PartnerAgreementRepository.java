package com.safar.user.agreement;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PartnerAgreementRepository extends JpaRepository<PartnerAgreement, UUID> {
    List<PartnerAgreement> findByUserIdOrderByCreatedAtDesc(UUID userId);
    List<PartnerAgreement> findByUserIdAndPartnerTypeAndStatusIn(UUID userId, PartnerAgreement.PartnerType type,
                                                                 List<PartnerAgreement.Status> statuses);
    List<PartnerAgreement> findTop500ByStatusOrderByCreatedAtDesc(PartnerAgreement.Status status);
    List<PartnerAgreement> findTop500ByOrderByCreatedAtDesc();
}
