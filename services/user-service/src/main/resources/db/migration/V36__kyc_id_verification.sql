-- Automatic identity checks (PAN, Aadhaar OTP, bank, GSTIN, licence, face match).
-- Every provider call is logged; only the last 4 characters of a number are kept.
CREATE TABLE IF NOT EXISTS users.id_verification_checks (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id        UUID         NOT NULL,
    check_type     VARCHAR(30)  NOT NULL,
    provider       VARCHAR(30)  NOT NULL,
    outcome        VARCHAR(15)  NOT NULL,
    input_masked   VARCHAR(40),
    name_on_record VARCHAR(200),
    name_matches   BOOLEAN,
    reference      VARCHAR(100),
    message        VARCHAR(300),
    score          DOUBLE PRECISION,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_id_checks_user_type_time
    ON users.id_verification_checks (user_id, check_type, created_at);

-- What the checks found, per host. verification_provider NULL = the old flow, which
-- marked Aadhaar/PAN/bank/GST verified with no check at all.
ALTER TABLE users.host_kyc
    ADD COLUMN IF NOT EXISTS verification_provider VARCHAR(30),
    ADD COLUMN IF NOT EXISTS pan_name_on_record    VARCHAR(200),
    ADD COLUMN IF NOT EXISTS pan_verified_at       TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS aadhaar_otp_ref       VARCHAR(100),
    ADD COLUMN IF NOT EXISTS aadhaar_otp_sent_at   TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS aadhaar_name_on_record VARCHAR(200),
    ADD COLUMN IF NOT EXISTS aadhaar_verified_at   TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS bank_name_on_record   VARCHAR(200),
    ADD COLUMN IF NOT EXISTS bank_verified_at      TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS gst_name_on_record    VARCHAR(200),
    ADD COLUMN IF NOT EXISTS face_match_score      DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS check_notes           VARCHAR(1000);
