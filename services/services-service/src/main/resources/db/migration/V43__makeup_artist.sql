-- V43: MAKEUP_ARTIST becomes a self-onboardable service-leg type.
--
-- Bridal, party and engagement makeup artists. Joined-inheritance child of
-- services.service_listings, same pattern as mehendi_attributes. Customers book
-- the artist's storefront items (e.g. "Bridal HD makeup", "Party makeup per person");
-- bookings have menuDescription.type = MAKEUP_ARTIST. Commission rows already exist (V25).

CREATE TABLE IF NOT EXISTS services.makeup_artist_attributes (
    service_listing_id          UUID PRIMARY KEY REFERENCES services.service_listings(id) ON DELETE CASCADE,
    makeup_styles               VARCHAR(40)[],   -- BRIDAL, ENGAGEMENT, PARTY, HD, AIRBRUSH, NATURAL, GROOM, PHOTOSHOOT
    services_offered            VARCHAR(40)[],   -- HAIRSTYLING, SAREE_DRAPING, DUPATTA_SETTING, NAIL_ART, LASHES, TRIAL
    brands_used                 VARCHAR(200),    -- free text: MAC, Huda Beauty, Kryolan, ...
    team_size                   INT,             -- artists they can send to one event
    experience_years            INT,
    travels_to_venue            BOOLEAN,
    has_studio                  BOOLEAN          -- customers can come to their studio / salon
);
