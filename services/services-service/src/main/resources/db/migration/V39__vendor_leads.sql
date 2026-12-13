-- V39: Vendor leads — prospective vendors found by the BD team (JustDial look-ups,
-- field visits, referrals, expos) before they are invited.
--
-- Flow: admin bulk-imports numbers → each lead is invited from the admin queue with
-- one click (opens WhatsApp on the admin's phone with the invite link pre-filled) →
-- the invite row (services.vendor_invites) then tracks opened / submitted / approved.
--
-- One lead per phone + service type. NOT_INTERESTED leads (the vendor said no or
-- replied STOP) are never re-imported or re-invited.

CREATE TABLE IF NOT EXISTS services.vendor_leads (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    phone             VARCHAR(20)  NOT NULL,             -- E.164, Indian mobile (+91XXXXXXXXXX)
    business_name     VARCHAR(200),
    service_type      VARCHAR(40)  NOT NULL,             -- ServiceListingType
    city              VARCHAR(80),
    locality          VARCHAR(120),
    source            VARCHAR(20)  NOT NULL DEFAULT 'OTHER',
    notes             TEXT,
    status            VARCHAR(20)  NOT NULL DEFAULT 'NEW',
    invite_id         UUID REFERENCES services.vendor_invites(id) ON DELETE SET NULL,
    invited_at        TIMESTAMPTZ,
    invite_count      INT          NOT NULL DEFAULT 0,
    status_note       VARCHAR(300),
    created_by        UUID,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT uq_vendor_leads_phone_type UNIQUE (phone, service_type),
    CONSTRAINT chk_vendor_leads_source CHECK (source IN ('JUSTDIAL','GOOGLE_MAPS','FIELD_VISIT','REFERRAL','EXPO','INDIAMART','OTHER')),
    CONSTRAINT chk_vendor_leads_status CHECK (status IN ('NEW','INVITED','NOT_INTERESTED','INVALID'))
);

CREATE INDEX IF NOT EXISTS idx_vendor_leads_status ON services.vendor_leads(status, created_at);
CREATE INDEX IF NOT EXISTS idx_vendor_leads_type_city ON services.vendor_leads(service_type, city);
