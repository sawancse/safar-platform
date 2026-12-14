-- V41: TENT_HOUSE becomes a self-onboardable service-leg type.
--
-- Tent houses (shamiana / pandal / waterproof tent / German hanger suppliers)
-- that set up and dismantle the structure for weddings and functions, usually
-- with chairs, tables, lighting, coolers and a generator. Joined-inheritance
-- child of services.service_listings, same pattern as decor_attributes.
-- Customers book the vendor's storefront items (priced per event);
-- bookings have menuDescription.type = TENT_HOUSE.

CREATE TABLE IF NOT EXISTS services.tent_house_attributes (
    service_listing_id          UUID PRIMARY KEY REFERENCES services.service_listings(id) ON DELETE CASCADE,
    tent_types                  VARCHAR(40)[],   -- WATERPROOF_PANDAL, SHAMIANA, GERMAN_HANGER, DOME, CANOPY, MANDAP
    supplies                    VARCHAR(40)[],   -- CHAIRS, TABLES, SOFAS, STAGE, LIGHTING, GENERATOR, COOLERS_FANS, CARPETS, CROCKERY, CATERING_COUNTERS
    max_covered_area_sqft       INT,             -- largest area they can cover in one job
    largest_event_handled_pax   INT,
    setup_included              BOOLEAN,         -- setup + dismantle by the vendor's crew
    crew_size_default           INT
);

-- Commission: material-heavy like decor.
INSERT INTO services.commission_rate_config (service_type, tier, commission_pct, promotion_threshold, notes)
VALUES
  ('TENT_HOUSE', 'STARTER',    12.00,  0, 'High ticket — heavy material + labour cost share'),
  ('TENT_HOUSE', 'PRO',        10.00, 10, NULL),
  ('TENT_HOUSE', 'COMMERCIAL',  8.00, 50, NULL)
ON CONFLICT (service_type, tier) DO NOTHING;
