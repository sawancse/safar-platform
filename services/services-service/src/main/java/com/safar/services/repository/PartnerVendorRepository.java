package com.safar.services.repository;

import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.enums.VendorServiceType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerVendorRepository extends JpaRepository<PartnerVendor, UUID> {

    /**
     * All vendor rows linked to a user account. A stub is created per
     * ServiceListing, so a user with several listings (e.g. pandit + appliance
     * rental) has several rows — never assume there is only one.
     */
    List<PartnerVendor> findAllByUserId(UUID userId);

    /** V28 — locate the stub created for a specific ServiceListing. */
    Optional<PartnerVendor> findByServiceListingId(UUID serviceListingId);

    /**
     * NOTE: Spring Data JPA does not parse `NullsLast` as a keyword in derived query
     * method names — it treats it as a property. Use explicit @Query for ordering
     * with NULLS LAST.
     */
    @Query("SELECT v FROM PartnerVendor v WHERE v.serviceType = :serviceType " +
           "ORDER BY v.ratingAvg DESC NULLS LAST, v.createdAt DESC")
    List<PartnerVendor> findByServiceTypeOrderedByRating(@Param("serviceType") VendorServiceType serviceType);

    @Query("SELECT v FROM PartnerVendor v WHERE v.serviceType = :serviceType AND v.active = true " +
           "ORDER BY v.ratingAvg DESC NULLS LAST, v.createdAt DESC")
    List<PartnerVendor> findByServiceTypeActiveOrderedByRating(@Param("serviceType") VendorServiceType serviceType);

    /**
     * Eligible vendors for assignment: active, KYC verified, service_type matches,
     * and either serves anywhere (empty cities array) or includes the booking city
     * under any of its names (lowercase, see ServiceCoverage.cityNames). The home town of the
     * vendor's own listing counts too.
     */
    @Query(value = """
        SELECT * FROM chefs.partner_vendors v
        WHERE v.service_type = :serviceType
          AND v.active = TRUE
          AND v.kyc_status = 'VERIFIED'
          AND (
                cardinality(v.service_cities) = 0
             OR EXISTS (SELECT 1 FROM unnest(v.service_cities) c
                        WHERE LOWER(TRIM(c)) = ANY(CAST(:cityNames AS text[])))
             OR EXISTS (SELECT 1 FROM services.service_listings l
                        WHERE l.id = v.service_listing_id
                          AND LOWER(TRIM(l.home_city)) = ANY(CAST(:cityNames AS text[])))
          )
        ORDER BY v.rating_avg DESC NULLS LAST, v.jobs_completed DESC, v.created_at DESC
        """, nativeQuery = true)
    List<PartnerVendor> findEligible(@Param("serviceType") String serviceType,
                                     @Param("cityNames") String[] cityNames);

    /**
     * Self-service vendor stubs created via ensurePartnerVendorStub before
     * UserClient backfill landed have user_id set but blank phone/email.
     * Used by the startup backfill to repair contact details from user-service.
     */
    @Query(value = """
        SELECT * FROM chefs.partner_vendors
        WHERE user_id IS NOT NULL
          AND (phone IS NULL OR phone = '' OR email IS NULL OR email = '')
        """, nativeQuery = true)
    List<PartnerVendor> findMissingContactWithUser();
}
