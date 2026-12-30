-- V66: COOK becomes a self-onboardable vendor type, like the others.
--
-- A cook signs up with the vendor form (documents, payout details, review). On approval the
-- listing creates or updates the cook's page (chefs.chef_profiles), which customers keep using:
-- chef_profile_id links the two. Existing cooks keep working without a listing.
-- Commission rows already exist (V25).

CREATE TABLE IF NOT EXISTS services.cook_attributes (
    service_listing_id      UUID PRIMARY KEY REFERENCES services.service_listings(id) ON DELETE CASCADE,
    chef_profile_id         UUID,            -- set on approval
    chef_type               VARCHAR(30),     -- DOMESTIC, PROFESSIONAL, EVENT_SPECIALIST
    cuisines                VARCHAR(40)[],   -- SOUTH_INDIAN, NORTH_INDIAN, BENGALI, ...
    specialties             TEXT,
    localities              TEXT,
    languages               VARCHAR(500),
    experience_years        INT,
    daily_rate_rupees       INT,
    monthly_rate_rupees     INT,
    event_plate_rupees      INT,             -- lowest price per plate for events
    event_min_pax           INT,
    event_max_pax           INT
);
