package com.safar.services.dto;

import java.time.LocalDate;

/**
 * Customer asks a driver partner for a trip, priced from the partner's rate card.
 *
 * service: DRIVER_ONLY (customer's car) | WITH_CAR (partner's car, carId from the rate card)
 * mode:    LOCAL (hours) | OUTSTATION (days, destination)
 * estKm:   the customer's distance estimate; the final bill uses the odometer.
 */
public record DriverBookingRequest(
        String service,
        String carId,
        String mode,
        Integer hours,
        Integer days,
        Integer estKm,
        String destination,
        String customerCarType,       // DRIVER_ONLY: HATCHBACK / SEDAN / SUV / LUXURY
        String customerTransmission,  // DRIVER_ONLY: MANUAL / AUTOMATIC
        LocalDate date,
        String pickupTime,            // HH:mm
        String pickupAddress,
        String city,
        String pincode,
        String customerName,
        String customerPhone,
        String customerEmail,
        String notes
) {}
