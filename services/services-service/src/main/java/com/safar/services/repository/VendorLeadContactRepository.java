package com.safar.services.repository;

import com.safar.services.entity.VendorLeadContact;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface VendorLeadContactRepository extends JpaRepository<VendorLeadContact, UUID> {

    List<VendorLeadContact> findByCreatedAtGreaterThanEqual(OffsetDateTime since);
}
