package com.safar.services.dto;

import java.time.LocalDate;

/**
 * Customer asks a venue for a date, priced from the venue's rate card.
 *
 * session:   LUNCH | DINNER | FULL_DAY
 * packageId: a menu package from the rate card; null = venue only (when catering is optional)
 * occasion:  WEDDING, RECEPTION, ENGAGEMENT, SANGEET, MEHENDI, HALDI, BIRTHDAY, ANNIVERSARY, CORPORATE, OTHER
 */
public record VenueBookingRequest(
        LocalDate date,
        String session,
        Integer guests,
        String packageId,
        String occasion,
        String customerName,
        String customerPhone,
        String customerEmail,
        String notes
) {}
