package com.safar.services.repository;

import com.safar.services.entity.ServiceItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface ServiceItemRepository extends JpaRepository<ServiceItem, UUID> {

    List<ServiceItem> findByServiceListingIdAndStatusOrderByDisplayOrderAsc(UUID serviceListingId, String status);

    List<ServiceItem> findByServiceListingId(UUID serviceListingId);

    /** Cheapest ACTIVE priced item per listing: [listing_id, base_price_paise, options_json] (search "from" price). */
    @org.springframework.data.jpa.repository.Query(value = """
        SELECT DISTINCT ON (i.service_listing_id) i.service_listing_id, i.base_price_paise, CAST(i.options_json AS text)
          FROM services.service_items i
         WHERE i.status = 'ACTIVE' AND i.base_price_paise > 0
           AND i.service_listing_id IN (:listingIds)
         ORDER BY i.service_listing_id, i.base_price_paise ASC
        """, nativeQuery = true)
    List<Object[]> findCheapestActive(java.util.Collection<UUID> listingIds);
}
