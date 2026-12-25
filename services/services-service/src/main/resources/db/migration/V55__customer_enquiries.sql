-- "Tell us what you need, we'll call you": customers who want help instead of booking online.
CREATE TABLE IF NOT EXISTS services.customer_enquiries (
    id                  BIGSERIAL    PRIMARY KEY,
    name                VARCHAR(120) NOT NULL,
    phone               VARCHAR(20)  NOT NULL,
    service_type        VARCHAR(40)  NOT NULL,   -- a vendor type, STAY or OTHER
    city                VARCHAR(80)  NOT NULL,
    event_date          DATE,
    message             VARCHAR(500),
    service_listing_id  UUID,                    -- the vendor page it was sent from, if any
    page                VARCHAR(200),
    utm_source          VARCHAR(60),
    utm_medium          VARCHAR(60),
    utm_campaign        VARCHAR(60),
    status              VARCHAR(12)  NOT NULL DEFAULT 'NEW' CHECK (status IN ('NEW', 'CONTACTED', 'BOOKED', 'LOST')),
    note                VARCHAR(300),
    contacted_at        TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_customer_enquiries_phone   ON services.customer_enquiries (phone, created_at);
CREATE INDEX IF NOT EXISTS idx_customer_enquiries_created ON services.customer_enquiries (created_at);
