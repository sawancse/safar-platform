-- V32: APPLIANCE_RENTAL becomes a self-onboardable service-leg type.
--
-- Kitchen appliances / utensils / crockery rental partners (electric grills,
-- induction kadai, chafing dishes, dispensers, knives + chopping boards, ...).
-- Joined-inheritance child of services.service_listings, same pattern as
-- staff_attributes. Individual rentable items live in services.service_items
-- (base_price_paise = per-day rate).

CREATE TABLE IF NOT EXISTS services.appliance_rental_attributes (
    service_listing_id          UUID PRIMARY KEY REFERENCES services.service_listings(id) ON DELETE CASCADE,
    rental_categories           VARCHAR(40)[],                            -- COOKING, WARMING, PREP, BEVERAGE, UTENSILS, CROCKERY, SERVING
    delivery_mode               VARCHAR(20),                              -- SELF, PARTNER, PICKUP_ONLY
    setup_assistance            BOOLEAN,
    cleaning_included           BOOLEAN,
    min_rental_days             INT,
    security_deposit_paise      BIGINT,
    max_event_pax               INT
);
