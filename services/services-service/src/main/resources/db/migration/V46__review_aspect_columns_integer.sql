-- V45 created the aspect-star columns as SMALLINT; the entity maps them as Integer and
-- Hibernate's schema validation rejects the mismatch. The CHECK constraints are kept.
ALTER TABLE chefs.event_bookings
    ALTER COLUMN rating_quality     TYPE INTEGER,
    ALTER COLUMN rating_punctuality TYPE INTEGER,
    ALTER COLUMN rating_value       TYPE INTEGER;
