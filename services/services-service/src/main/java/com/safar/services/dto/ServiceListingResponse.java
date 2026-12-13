package com.safar.services.dto;

import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.enums.ServiceListingStatus;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Public/private projection of a ServiceListing parent. Type-specific fields
 * (cake/singer/pandit/...) are exposed via separate per-type endpoints when
 * the wizard or storefront needs them.
 */
public record ServiceListingResponse(
        UUID id,
        UUID vendorUserId,
        String serviceType,
        String businessName,
        String vendorSlug,
        String heroImageUrl,
        String tagline,
        String aboutMd,
        Integer foundedYear,
        ServiceListingStatus status,
        String rejectionReason,
        List<String> cities,
        String homeCity,
        String homePincode,
        BigDecimal homeLat,
        BigDecimal homeLng,
        Integer deliveryRadiusKm,
        Boolean outstationCapable,
        List<String> servicePincodes,
        List<String> deliveryChannels,
        String pricingPattern,
        String pricingFormula,
        String calendarMode,
        Integer defaultLeadTimeHours,
        String cancellationPolicy,
        String bookingMode,
        java.util.Map<String, Object> driverRates,   // DRIVER_HIRE only: the partner's rate card
        java.util.Map<String, Object> venue,         // VENUE only: venue details + rate card (see venueOf)
        BigDecimal avgRating,
        Integer ratingCount,
        Integer completedBookingsCount,
        String trustTier,
        String commissionTier,
        BigDecimal commissionPctOverride,
        String subscriptionPlan,
        OffsetDateTime subscriptionExpiresAt,
        Boolean hasPendingChanges,
        String pendingChanges,
        OffsetDateTime pendingChangesSubmittedAt,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
    public static ServiceListingResponse from(ServiceListing l) {
        return new ServiceListingResponse(
                l.getId(),
                l.getVendorUserId(),
                l.getServiceType(),
                l.getBusinessName(),
                l.getVendorSlug(),
                l.getHeroImageUrl(),
                l.getTagline(),
                l.getAboutMd(),
                l.getFoundedYear(),
                l.getStatus(),
                l.getRejectionReason(),
                l.getCities(),
                l.getHomeCity(),
                l.getHomePincode(),
                l.getHomeLat(),
                l.getHomeLng(),
                l.getDeliveryRadiusKm(),
                l.getOutstationCapable(),
                l.getServicePincodes(),
                l.getDeliveryChannels(),
                l.getPricingPattern(),
                l.getPricingFormula(),
                l.getCalendarMode(),
                l.getDefaultLeadTimeHours(),
                l.getCancellationPolicy(),
                l.getBookingMode() == null ? "PAY_ADVANCE" : l.getBookingMode(),
                l instanceof com.safar.services.entity.DriverAttributes d ? d.getRateCard() : null,
                l instanceof com.safar.services.entity.VenueAttributes v ? venueOf(v) : null,
                l.getAvgRating(),
                l.getRatingCount(),
                l.getCompletedBookingsCount(),
                l.getTrustTier(),
                l.getCommissionTier(),
                l.getCommissionPctOverride(),
                l.getSubscriptionPlan(),
                l.getSubscriptionExpiresAt(),
                l.getHasPendingChanges(),
                l.getPendingChanges(),
                l.getPendingChangesSubmittedAt(),
                l.getCreatedAt(),
                l.getUpdatedAt()
        );
    }

    static java.util.Map<String, Object> venueOf(com.safar.services.entity.VenueAttributes v) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("venueType", v.getVenueType());
        m.put("locality", v.getLocality());
        m.put("address", v.getAddress());
        m.put("roomsCount", v.getRoomsCount());
        m.put("parkingCapacity", v.getParkingCapacity());
        m.put("outsideCateringAllowed", v.getOutsideCateringAllowed());
        m.put("outsideDecorAllowed", v.getOutsideDecorAllowed());
        m.put("alcoholAllowed", v.getAlcoholAllowed());
        m.put("djAllowed", v.getDjAllowed());
        m.put("lateNightAllowed", v.getLateNightAllowed());
        m.put("amenities", v.getAmenities());
        m.put("photos", v.getPhotos());
        m.put("pricing", v.getPricing());
        m.put("vegPlatePaise", v.getVegPlatePaise());
        m.put("nonvegPlatePaise", v.getNonvegPlatePaise());
        m.put("maxGuests", v.getMaxGuests());
        return m;
    }
}
