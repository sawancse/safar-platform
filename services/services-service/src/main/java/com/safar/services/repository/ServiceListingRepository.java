package com.safar.services.repository;

import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.enums.ServiceListingStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ServiceListingRepository extends JpaRepository<ServiceListing, UUID> {

    Optional<ServiceListing> findByVendorSlug(String vendorSlug);

    boolean existsByVendorSlug(String vendorSlug);

    List<ServiceListing> findByVendorUserId(UUID vendorUserId);

    List<ServiceListing> findByStatus(ServiceListingStatus status);

    List<ServiceListing> findByServiceTypeAndStatus(String serviceType, ServiceListingStatus status);

    List<ServiceListing> findByHasPendingChangesTrue();

    /**
     * IDs of VERIFIED listings, each filter optional (null = any). City matches the home
     * city or any service city in cities[], case-insensitively. Returns IDs, not entities:
     * ServiceListing has joined attribute tables (e.g. appliance rental) that a native
     * "SELECT l.*" cannot map; load the rows with findAllById.
     */
    @Query(value = """
        SELECT l.id
          FROM services.service_listings l
         WHERE l.status = 'VERIFIED'
           AND (CAST(:serviceType AS text) IS NULL OR l.service_type = CAST(:serviceType AS text))
           AND (CAST(:city AS text) IS NULL
                OR lower(l.home_city) = lower(CAST(:city AS text))
                OR EXISTS (SELECT 1 FROM unnest(l.cities) c WHERE lower(c) = lower(CAST(:city AS text))))
        """, nativeQuery = true)
    List<UUID> findVerifiedIds(String serviceType, String city);

    /**
     * Listings VERIFIED on a given date — joins service_listing_availability so
     * we only return listings with status='AVAILABLE' for that date (and not
     * BOOKED/BLACKOUT). Powers The-Knot-style "available on my wedding date"
     * filter — competitive differentiator that no India platform has.
     *
     * NOTE: returns listings that have NO availability row for the date too,
     * since vendors who haven't blocked dates are implicitly available. Only
     * AVAILABLE rows in the calendar table count. Returns IDs (see findVerifiedIds).
     */
    @Query(value = """
        SELECT l.id
          FROM services.service_listings l
          LEFT JOIN services.service_listing_availability a
                 ON a.service_listing_id = l.id AND a.date = :date
         WHERE l.status = 'VERIFIED'
           AND (CAST(:serviceType AS text) IS NULL OR l.service_type = CAST(:serviceType AS text))
           AND (CAST(:city AS text) IS NULL
                OR lower(l.home_city) = lower(CAST(:city AS text))
                OR EXISTS (SELECT 1 FROM unnest(l.cities) c WHERE lower(c) = lower(CAST(:city AS text))))
           AND (a.id IS NULL OR a.status = 'AVAILABLE')
        """, nativeQuery = true)
    List<UUID> findVerifiedIdsAvailableOn(java.time.LocalDate date, String serviceType, String city);
}
