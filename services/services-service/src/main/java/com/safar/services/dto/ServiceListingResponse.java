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
        java.util.Map<String, Object> tentHouse,     // TENT_HOUSE only: tents, supplies, included days, extra-day rate
        java.util.Map<String, Object> mehendi,       // MEHENDI only: styles, henna, team
        java.util.Map<String, Object> makeupArtist,  // MAKEUP_ARTIST only: styles, services, brands, team
        java.util.Map<String, Object> interiorDesigner, // INTERIOR_DESIGNER only: styles, scope, budget, 3D, execution
        java.util.Map<String, Object> carpenter,     // CARPENTER only: work types, materials, workshop, warranty
        java.util.Map<String, Object> cook,          // COOK only: cuisines, rates, and the page customers book on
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
        OffsetDateTime updatedAt,
        BigDecimal commissionPct      // the vendor's own dashboard only: today's rate on a booking from their page
) {
    public static ServiceListingResponse from(ServiceListing l) {
        return from(l, null);
    }

    public static ServiceListingResponse from(ServiceListing l, BigDecimal commissionPct) {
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
                l instanceof com.safar.services.entity.TentHouseAttributes t ? tentOf(t) : null,
                l instanceof com.safar.services.entity.MehendiAttributes mh ? mehendiOf(mh) : null,
                l instanceof com.safar.services.entity.MakeupArtistAttributes mu ? makeupOf(mu) : null,
                l instanceof com.safar.services.entity.InteriorDesignerAttributes id ? interiorOf(id) : null,
                l instanceof com.safar.services.entity.CarpenterAttributes cp ? carpenterOf(cp) : null,
                l instanceof com.safar.services.entity.CookAttributes ck ? cookOf(ck) : null,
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
                l.getUpdatedAt(),
                commissionPct
        );
    }

    static java.util.Map<String, Object> tentOf(com.safar.services.entity.TentHouseAttributes t) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("tentTypes", t.getTentTypes());
        m.put("supplies", t.getSupplies());
        m.put("maxCoveredAreaSqft", t.getMaxCoveredAreaSqft());
        m.put("largestEventHandledPax", t.getLargestEventHandledPax());
        m.put("setupIncluded", t.getSetupIncluded());
        m.put("crewSizeDefault", t.getCrewSizeDefault());
        m.put("includedDays", t.getIncludedDays());
        m.put("extraDayRupees", t.getExtraDayRupees());
        return m;
    }

    static java.util.Map<String, Object> mehendiOf(com.safar.services.entity.MehendiAttributes x) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("mehendiStyles", x.getMehendiStyles());
        m.put("organicHenna", x.getOrganicHenna());
        m.put("teamSize", x.getTeamSize());
        m.put("guestHandsPerHour", x.getGuestHandsPerHour());
        m.put("experienceYears", x.getExperienceYears());
        m.put("travelsToVenue", x.getTravelsToVenue());
        return m;
    }

    static java.util.Map<String, Object> makeupOf(com.safar.services.entity.MakeupArtistAttributes x) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("makeupStyles", x.getMakeupStyles());
        m.put("servicesOffered", x.getServicesOffered());
        m.put("brandsUsed", x.getBrandsUsed());
        m.put("teamSize", x.getTeamSize());
        m.put("experienceYears", x.getExperienceYears());
        m.put("travelsToVenue", x.getTravelsToVenue());
        m.put("hasStudio", x.getHasStudio());
        return m;
    }

    static java.util.Map<String, Object> interiorOf(com.safar.services.entity.InteriorDesignerAttributes x) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("designStyles", x.getDesignStyles());
        m.put("servicesOffered", x.getServicesOffered());
        m.put("projectTypes", x.getProjectTypes());
        m.put("minProjectBudgetRupees", x.getMinProjectBudgetRupees());
        m.put("experienceYears", x.getExperienceYears());
        m.put("teamSize", x.getTeamSize());
        m.put("provides3dDesigns", x.getProvides3dDesigns());
        m.put("executionIncluded", x.getExecutionIncluded());
        m.put("warrantyYears", x.getWarrantyYears());
        m.put("iiidMember", x.getIiidMember());
        return m;
    }

    static java.util.Map<String, Object> carpenterOf(com.safar.services.entity.CarpenterAttributes x) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("workTypes", x.getWorkTypes());
        m.put("materials", x.getMaterials());
        m.put("experienceYears", x.getExperienceYears());
        m.put("teamSize", x.getTeamSize());
        m.put("hasWorkshop", x.getHasWorkshop());
        m.put("doesSmallRepairs", x.getDoesSmallRepairs());
        m.put("warrantyMonths", x.getWarrantyMonths());
        return m;
    }

    static java.util.Map<String, Object> cookOf(com.safar.services.entity.CookAttributes x) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("chefProfileId", x.getChefProfileId());
        m.put("chefType", x.getChefType());
        m.put("cuisines", x.getCuisines());
        m.put("specialties", x.getSpecialties());
        m.put("experienceYears", x.getExperienceYears());
        m.put("dailyRateRupees", x.getDailyRateRupees());
        m.put("monthlyRateRupees", x.getMonthlyRateRupees());
        m.put("eventPlateRupees", x.getEventPlateRupees());
        return m;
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
