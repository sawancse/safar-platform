package com.safar.services.repository;

import com.safar.services.entity.VendorBankAccount;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VendorBankAccountRepository extends JpaRepository<VendorBankAccount, UUID> {
    Optional<VendorBankAccount> findByVendorUserId(UUID vendorUserId);
    List<VendorBankAccount> findByStatusOrderByUpdatedAtAsc(String status);
}
