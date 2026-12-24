package com.safar.booking.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface ListingServiceClient {
    boolean isAvailable(UUID listingId, LocalDateTime checkIn, LocalDateTime checkOut);
    long getBasePricePaise(UUID listingId);
    /** Prices after the host's pricing rules, checkOut exclusive. Throws if they can't be confirmed. */
    StayPrices getStayPrices(UUID listingId, LocalDate checkIn, LocalDate checkOut);
    UUID getHostId(UUID listingId);
    List<UUID> getGroupListingIds(UUID groupId);
    int getGroupBundleDiscountPct(UUID groupId);
    String getCity(UUID listingId);

    String getListingTitle(UUID listingId);
    default String getListingPhotoUrl(UUID listingId) { return null; }
    default String getListingAddress(UUID listingId) { return null; }
    default String getHostName(UUID listingId) { return null; }
    long getCleaningFeePaise(UUID listingId);
    String getHostTier(UUID hostId);

    // Availability management
    void blockDates(UUID listingId, LocalDate from, LocalDate to);
    void unblockDates(UUID listingId, LocalDate from, LocalDate to);

    // Room type methods
    long getRoomTypePrice(UUID listingId, UUID roomTypeId);
    String getRoomTypeName(UUID listingId, UUID roomTypeId);
    void decrementRoomTypeAvailability(UUID roomTypeId, LocalDate from, LocalDate to, int count);
    void incrementRoomTypeAvailability(UUID roomTypeId, LocalDate from, LocalDate to, int count);
    default void incrementRoomTypeOccupancy(UUID roomTypeId, int rooms) {}
    default void decrementRoomTypeOccupancy(UUID roomTypeId, int rooms) {}

    // PG/Hotel listing type support
    String getListingType(UUID listingId);
    Integer getNoticePeriodDays(UUID listingId);
    /** FREE, MODERATE or STRICT; null when listing-service can't be asked. */
    default String getCancellationPolicy(UUID listingId) { return null; }
    Long getSecurityDepositPaise(UUID listingId);

    // Validation methods (new)
    Map<String, Object> checkAvailability(UUID listingId, LocalDate checkIn, LocalDate checkOut);
    Map<String, Object> checkRoomTypeAvailability(UUID roomTypeId, LocalDate checkIn, LocalDate checkOut);
    Integer getMaxGuests(UUID listingId);
    Integer getTotalRooms(UUID listingId);
    Boolean getPetFriendly(UUID listingId);
    Integer getMaxPets(UUID listingId);
    Integer getRoomTypeMaxGuests(UUID roomTypeId);

    // Pricing unit (NIGHT, HOUR, MONTH)
    default String getPricingUnit(UUID listingId) { return "NIGHT"; }

    // Long-stay discounts (Booking.com/MakeMyTrip style) — host-configurable per listing
    default int getWeeklyDiscountPercent(UUID listingId) { return 0; }
    default int getMonthlyDiscountPercent(UUID listingId) { return 0; }

    // Non-refundable & Pay-at-Property
    default int getNonRefundableDiscountPercent(UUID listingId) { return 10; }
    default int getPartialPrepaidPercent(UUID listingId) { return 30; }
    default boolean isPartialPrepaidEnabled(UUID listingId) { return false; }

    // Room type inclusions
    List<Map<String, Object>> getRoomTypeInclusions(UUID roomTypeId);

    // Room type info (sharingType, count, totalBeds etc.)
    default Map<String, Object> getRoomTypeInfo(UUID roomTypeId) { return Map.of(); }

    // Room type security deposit (PG/Co-living per-bed deposit from room type)
    default Long getRoomTypeSecurityDepositPaise(UUID roomTypeId) { return null; }

    // Micro-insurance / stay protection — host-configurable per listing
    default boolean isInsuranceEnabled(UUID listingId) { return false; }
    default Long getInsuranceAmountPaise(UUID listingId) { return null; }

    // Maintenance / society upkeep charge for monthly rentals — host-configurable per listing
    default long getMaintenanceChargePaise(UUID listingId) { return 0L; }
    default boolean isMaintenanceIncluded(UUID listingId) { return false; }
}
