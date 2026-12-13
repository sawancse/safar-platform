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
     * Listings VERIFIED and free on a given date (service_listing_availability).
     * Powers The-Knot-style "available on my wedding date"
     * filter — competitive differentiator that no India platform has.
     *
     * NOTE: returns listings that have NO availability row for the date too,
     * since vendors who haven't blocked dates are implicitly available.
     * BOOKED / BLACKOUT rows take a listing out; HIGH_DEMAND still counts as available.
     * Venues book by session: one is out only when the whole day is taken (a whole-day or
     * FULL_DAY row) or both LUNCH and DINNER are. Returns IDs (see findVerifiedIds).
     */
    @Query(value = """
        SELECT l.id
          FROM services.service_listings l
         WHERE l.status = 'VERIFIED'
           AND (CAST(:serviceType AS text) IS NULL OR l.service_type = CAST(:serviceType AS text))
           AND (CAST(:city AS text) IS NULL
                OR lower(l.home_city) = lower(CAST(:city AS text))
                OR EXISTS (SELECT 1 FROM unnest(l.cities) c WHERE lower(c) = lower(CAST(:city AS text))))
           AND NOT EXISTS (
                SELECT 1 FROM services.service_listing_availability a
                 WHERE a.service_listing_id = l.id AND a.date = :date
                   AND a.status IN ('BOOKED', 'BLACKOUT')
                   AND (a.session IS NULL OR a.session = 'FULL_DAY'))
           AND (SELECT count(DISTINCT a.session) FROM services.service_listing_availability a
                 WHERE a.service_listing_id = l.id AND a.date = :date
                   AND a.status IN ('BOOKED', 'BLACKOUT')
                   AND a.session IN ('LUNCH', 'DINNER')) < 2
        """, nativeQuery = true)
    List<UUID> findVerifiedIdsAvailableOn(java.time.LocalDate date, String serviceType, String city);

    /**
     * Row lock on the parent listing, so two venue holds for the same listing run one after
     * the other. Native and id-only: a polymorphic JPQL lock would add outer joins to every
     * child table, which Postgres can't lock FOR UPDATE.
     */
    @Query(value = "SELECT id FROM services.service_listings WHERE id = :id FOR UPDATE", nativeQuery = true)
    java.util.Optional<UUID> lockById(@org.springframework.data.repository.query.Param("id") UUID id);
}
