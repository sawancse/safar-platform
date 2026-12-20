package com.safar.services.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * Customer asks a venue for a date, priced from the venue's rate card.
 *
 * session:   LUNCH | DINNER | FULL_DAY
 * packageId: a menu package from the rate card; null = venue only (when catering is optional)
 * extraIds:  priced extras from the rate card (tent, stage, decoration…); null = none
 * occasion:  WEDDING, RECEPTION, ENGAGEMENT, SANGEET, MEHENDI, HALDI, BIRTHDAY, ANNIVERSARY, CORPORATE, OTHER
 */
public record VenueBookingRequest(
        LocalDate date,
        String session,
        Integer guests,
        String packageId,
        List<String> extraIds,
        String occasion,
        String customerName,
        String customerPhone,
        String customerEmail,
        String notes
) {}
