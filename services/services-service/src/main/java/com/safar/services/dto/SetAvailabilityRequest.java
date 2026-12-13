package com.safar.services.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * Vendor sets a status for a batch of dates. {@code status} is AVAILABLE,
 * BLACKOUT or HIGH_DEMAND — BOOKED is system-managed and cannot be set here.
 * {@code session} (venues only): LUNCH, DINNER or FULL_DAY; null = the whole day.
 */
public record SetAvailabilityRequest(
        List<LocalDate> dates,
        String status,
        String notes,
        String session
) {
    public SetAvailabilityRequest(List<LocalDate> dates, String status, String notes) {
        this(dates, status, notes, null);
    }
}
