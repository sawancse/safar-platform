-- Richer storefront reviews: optional per-aspect stars from the customer and a
-- public reply from the vendor. All nullable; existing reviews stay as they are.
ALTER TABLE chefs.event_bookings
    ADD COLUMN IF NOT EXISTS rating_quality      SMALLINT,
    ADD COLUMN IF NOT EXISTS rating_punctuality  SMALLINT,
    ADD COLUMN IF NOT EXISTS rating_value        SMALLINT,
    ADD COLUMN IF NOT EXISTS reviewed_at         TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS vendor_reply        TEXT,
    ADD COLUMN IF NOT EXISTS vendor_replied_at   TIMESTAMPTZ;

ALTER TABLE chefs.event_bookings
    ADD CONSTRAINT chk_eb_rating_quality     CHECK (rating_quality     IS NULL OR rating_quality     BETWEEN 1 AND 5),
    ADD CONSTRAINT chk_eb_rating_punctuality CHECK (rating_punctuality IS NULL OR rating_punctuality BETWEEN 1 AND 5),
    ADD CONSTRAINT chk_eb_rating_value       CHECK (rating_value       IS NULL OR rating_value       BETWEEN 1 AND 5);
