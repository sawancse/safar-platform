-- Vendor payout bank account, captured at self-onboarding and approved by admin.
-- One account per vendor user (covers all their listings).
--   account_number_enc: AES-256-GCM (services-service EncryptedFieldConverter), never plaintext
--   account_last4:      for masked display without decrypting
--   proof_url:          cancelled cheque / passbook front page the admin checks against
--   status:             PENDING -> VERIFIED | REJECTED; any edit sends it back to PENDING
CREATE TABLE IF NOT EXISTS services.vendor_bank_accounts (
    id                   UUID         PRIMARY KEY,
    vendor_user_id       UUID         NOT NULL UNIQUE,
    account_holder_name  VARCHAR(120) NOT NULL,
    account_number_enc   TEXT         NOT NULL,
    account_last4        VARCHAR(4)   NOT NULL,
    ifsc                 VARCHAR(11)  NOT NULL,
    bank_name            VARCHAR(120),
    branch               VARCHAR(160),
    proof_url            TEXT         NOT NULL,
    status               VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    rejection_reason     TEXT,
    verified_by          UUID,
    verified_at          TIMESTAMPTZ,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_vendor_bank_status ON services.vendor_bank_accounts (status);
