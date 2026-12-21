-- Partner agreements between the platform and a host / vendor / driver, created
-- automatically when KYC or a listing is submitted. The rendered text is frozen
-- with its SHA-256, and the acceptance (typed name, time, IP, browser) is recorded.
CREATE TABLE IF NOT EXISTS users.partner_agreements (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id           UUID         NOT NULL,
    partner_type      VARCHAR(20)  NOT NULL,            -- HOST | VENDOR | DRIVER
    template_version  VARCHAR(30)  NOT NULL,
    status            VARCHAR(20)  NOT NULL,            -- PENDING_SIGNATURE | SIGNED | SUPERSEDED
    reference_no      VARCHAR(30)  NOT NULL UNIQUE,
    partner_name      VARCHAR(200) NOT NULL,
    business_name     VARCHAR(200),
    source_ref        VARCHAR(100),                     -- e.g. the service listing id
    content_html      TEXT         NOT NULL,
    content_sha256    VARCHAR(64)  NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    signed_at         TIMESTAMPTZ,
    signed_name       VARCHAR(200),
    signed_ip         VARCHAR(64),
    signed_user_agent VARCHAR(300),
    sign_method       VARCHAR(30),                      -- CLICKWRAP now; AADHAAR_ESIGN later
    superseded_at     TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS idx_partner_agreements_user ON users.partner_agreements (user_id, partner_type, status);
