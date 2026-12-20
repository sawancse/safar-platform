-- WhatsApp opt-in / opt-out history for vendors and property owners. Append-only: the newest row
-- for a phone is its current state, and older rows stay as proof of when and how consent was given.
CREATE TABLE IF NOT EXISTS services.whatsapp_consents (
    id              BIGSERIAL    PRIMARY KEY,
    phone           VARCHAR(20)  NOT NULL,
    action          VARCHAR(10)  NOT NULL CHECK (action IN ('OPT_IN', 'OPT_OUT')),
    name            VARCHAR(120),
    category        VARCHAR(20),
    city            VARCHAR(80),
    consent_text    TEXT,                    -- the exact sentence the person ticked
    source          VARCHAR(40)  NOT NULL,   -- page or link the form was opened from
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_whatsapp_consents_phone   ON services.whatsapp_consents (phone, id DESC);
CREATE INDEX IF NOT EXISTS idx_whatsapp_consents_created ON services.whatsapp_consents (created_at);
