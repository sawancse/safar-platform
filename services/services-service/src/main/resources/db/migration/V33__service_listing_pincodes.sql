-- Vendor-controlled service area by pincode.
-- Empty / NULL = no pincode restriction (coverage falls back to home city + cities[]).
ALTER TABLE services.service_listings
    ADD COLUMN IF NOT EXISTS service_pincodes VARCHAR(10)[];

CREATE INDEX IF NOT EXISTS idx_service_listings_service_pincodes
    ON services.service_listings USING GIN (service_pincodes);
