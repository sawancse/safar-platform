-- V37: DRIVER_HIRE becomes a self-onboardable service-leg type.
--
-- Driver partners (individual drivers or driver agencies) who drive the
-- customer's own car: in-city by the hour, outstation by the day, wedding /
-- event chauffeurs. Joined-inheritance child of services.service_listings,
-- same pattern as staff_attributes / appliance_rental_attributes.
-- Customer bookings are menuDescription.type = DRIVER_HIRE event bookings,
-- priced server-side (DriverHirePricing).

CREATE TABLE IF NOT EXISTS services.driver_attributes (
    service_listing_id          UUID PRIMARY KEY REFERENCES services.service_listings(id) ON DELETE CASCADE,
    agency_type                 VARCHAR(30),                              -- INDIVIDUAL_DRIVER, SMALL_AGENCY, LARGE_AGENCY
    trip_types                  VARCHAR(30)[],                            -- LOCAL, OUTSTATION, AIRPORT, EVENT
    car_types                   VARCHAR(30)[],                            -- HATCHBACK, SEDAN, SUV, LUXURY
    transmissions               VARCHAR(20)[],                            -- MANUAL, AUTOMATIC
    driver_count                INT,                                      -- drivers on the roster
    experience_years_avg        INT,
    languages_spoken            VARCHAR(40)[],
    uniform_provided            BOOLEAN,
    outstation_max_days         INT,
    -- Partner's own rates: driver-only (customer's car) and/or their cars priced
    -- per km or daily rent, fuel included / customer pays / by mileage.
    -- Validated by DriverRateCard; set from the vendor "Rates" page.
    rate_card                   JSONB
);

-- Commission: thin-margin labour, same as staff hire.
INSERT INTO services.commission_rate_config (service_type, tier, commission_pct, promotion_threshold, notes)
VALUES
  ('DRIVER_HIRE', 'STARTER',    10.00,  0, 'Thin margin — mostly labour cost'),
  ('DRIVER_HIRE', 'PRO',         8.00, 10, NULL),
  ('DRIVER_HIRE', 'COMMERCIAL',  6.00, 50, NULL)
ON CONFLICT (service_type, tier) DO NOTHING;
