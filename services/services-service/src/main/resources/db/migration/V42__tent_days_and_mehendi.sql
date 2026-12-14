-- V42: tent house day pricing + MEHENDI becomes a self-onboardable type.

-- Tent houses quote a package for a number of days (setup to removal);
-- extra days are charged per day. Rupees, as typed in the vendor wizard.
ALTER TABLE services.tent_house_attributes
    ADD COLUMN IF NOT EXISTS included_days     INT,
    ADD COLUMN IF NOT EXISTS extra_day_rupees  INT;

-- Mehndi artists (bridal + guest mehndi). Joined-inheritance child of
-- services.service_listings. Commission rows for MEHENDI already exist (V25).
CREATE TABLE IF NOT EXISTS services.mehendi_attributes (
    service_listing_id          UUID PRIMARY KEY REFERENCES services.service_listings(id) ON DELETE CASCADE,
    mehendi_styles              VARCHAR(40)[],   -- BRIDAL, ARABIC, RAJASTHANI, INDO_ARABIC, MARWARI, PORTRAIT, MINIMAL, GLITTER
    organic_henna               BOOLEAN,         -- natural cones, no chemicals
    team_size                   INT,             -- artists they can send to one event
    guest_hands_per_hour        INT,             -- per artist, simple guest designs
    experience_years            INT,
    travels_to_venue            BOOLEAN
);
