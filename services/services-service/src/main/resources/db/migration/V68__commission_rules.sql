-- Commission set by an admin for one vendor, or a flat rate for everyone (or one service) between two dates.
-- A rule is ended, never deleted, so it stays clear which rate applied when.
CREATE TABLE services.commission_rules (
    id            UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    vendor_id     UUID,                      -- chefs.partner_vendors; NULL = a flat rate for all vendors
    service_type  VARCHAR(30),               -- flat rate only; NULL = every service
    pct           NUMERIC(5,2)  NOT NULL CHECK (pct >= 0 AND pct <= 50),
    starts_on     DATE          NOT NULL,
    ends_on       DATE,                      -- last day; NULL = until ended (vendor rate only)
    note          TEXT,
    created_by    UUID          NOT NULL,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    ended_by      UUID,
    ended_at      TIMESTAMPTZ,
    CHECK (ends_on IS NULL OR ends_on >= starts_on),
    CHECK (vendor_id IS NOT NULL OR ends_on IS NOT NULL),
    CHECK (vendor_id IS NULL OR service_type IS NULL)
);
CREATE INDEX idx_commission_rules_vendor ON services.commission_rules (vendor_id) WHERE ended_at IS NULL;

-- The rate a booking goes back to when a vendor with an own rate is taken off it. NULL = no own rate used.
ALTER TABLE chefs.event_bookings ADD COLUMN standard_commission_pct NUMERIC(9,6);
ALTER TABLE chefs.chef_bookings  ADD COLUMN standard_commission_pct NUMERIC(9,6);
