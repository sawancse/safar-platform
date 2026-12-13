package com.safar.services.repository;

import com.safar.services.entity.VendorLead;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface VendorLeadRepository extends JpaRepository<VendorLead, UUID> {

    List<VendorLead> findByPhoneIn(Collection<String> phones);

    List<VendorLead> findTop1000ByOrderByCreatedAtDesc();

    long countByInvitedAtAfter(OffsetDateTime since);

    /** Last 10 digits of every phone already on a partner vendor (stored as +91…, 91… or bare 10 digits). */
    @Query(value = "SELECT DISTINCT right(regexp_replace(phone, '\\D', '', 'g'), 10) FROM chefs.partner_vendors " +
                   "WHERE phone IS NOT NULL AND right(regexp_replace(phone, '\\D', '', 'g'), 10) IN (:last10)",
           nativeQuery = true)
    List<String> findVendorPhonesAmong(Collection<String> last10);
}
