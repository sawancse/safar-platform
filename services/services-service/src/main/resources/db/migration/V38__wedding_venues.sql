-- V38: VENUE becomes a self-onboardable service-leg type (wedding / event venues).
--
-- Banquet halls, lawns, resorts, farmhouses, kalyana mandapams … priced per plate
-- (veg / non-veg packages) plus an optional venue rental per session, booked by
-- date + session (LUNCH / DINNER / FULL_DAY). Joined-inheritance child of
-- services.service_listings, same pattern as driver_attributes.
--
-- pricing (JSONB, validated by VenueRateCard, set only from the vendor "Venue pricing"
-- page): sessions, rental per session, min / max guests, menu packages, spaces.
-- veg_plate_paise / nonveg_plate_paise / max_guests are copies of the cheapest
-- package and the capacity, kept for browse filters and sorting.

CREATE TABLE IF NOT EXISTS services.venue_attributes (
    service_listing_id          UUID PRIMARY KEY REFERENCES services.service_listings(id) ON DELETE CASCADE,
    venue_type                  VARCHAR(30),                -- BANQUET_HALL, LAWN, RESORT, HOTEL, FARMHOUSE, KALYANA_MANDAPAM, HERITAGE, ROOFTOP, CONVENTION_CENTRE
    locality                    VARCHAR(120),
    address                     TEXT,
    rooms_count                 INT,                        -- guest rooms on site
    parking_capacity            INT,                        -- cars
    outside_catering_allowed    BOOLEAN,
    outside_decor_allowed       BOOLEAN,
    alcohol_allowed             BOOLEAN,
    dj_allowed                  BOOLEAN,
    late_night_allowed          BOOLEAN,                    -- music / events past 10 pm
    amenities                   VARCHAR(40)[],              -- AC, BRIDAL_ROOM, POWER_BACKUP, VALET, POOL, STAGE, …
    photos                      TEXT[],
    pricing                     JSONB,
    veg_plate_paise             BIGINT,
    nonveg_plate_paise          BIGINT,
    max_guests                  INT
);

-- Venues book by session: NULL = the whole day (every other listing type), else LUNCH / DINNER / FULL_DAY.
ALTER TABLE services.service_listing_availability
    ADD COLUMN IF NOT EXISTS session VARCHAR(20);

CREATE INDEX IF NOT EXISTS idx_availability_booking
    ON services.service_listing_availability (booking_id) WHERE booking_id IS NOT NULL;

-- Commission: high ticket size, so a lower take than services.
INSERT INTO services.commission_rate_config (service_type, tier, commission_pct, promotion_threshold, notes)
VALUES
  ('VENUE', 'STARTER',    8.00,  0, 'High ticket size — wedding / event venues'),
  ('VENUE', 'PRO',        6.00, 10, NULL),
  ('VENUE', 'COMMERCIAL', 5.00, 50, NULL)
ON CONFLICT (service_type, tier) DO NOTHING;
