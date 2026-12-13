package com.safar.services.repository;

import com.safar.services.entity.ServiceListingAvailability;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Repository
public interface ServiceListingAvailabilityRepository extends JpaRepository<ServiceListingAvailability, UUID> {

    List<ServiceListingAvailability> findByServiceListingIdAndDateBetweenOrderByDate(
            UUID serviceListingId, LocalDate from, LocalDate to);

    /** All rows on a date — venues can have one per session (LUNCH / DINNER / FULL_DAY) plus a whole-day row. */
    List<ServiceListingAvailability> findByServiceListingIdAndDate(UUID serviceListingId, LocalDate date);

    List<ServiceListingAvailability> findByBookingId(UUID bookingId);

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("DELETE FROM ServiceListingAvailability a WHERE a.bookingId = :bookingId")
    int deleteByBookingId(@org.springframework.data.repository.query.Param("bookingId") UUID bookingId);
}
