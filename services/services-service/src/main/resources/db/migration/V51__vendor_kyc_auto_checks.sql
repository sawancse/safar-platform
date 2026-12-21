-- Result of the automatic check run when a PAN or driving licence is uploaded
-- (user-service id-checks). The document still waits for admin approval.
ALTER TABLE services.vendor_kyc_documents
    ADD COLUMN IF NOT EXISTS check_outcome        VARCHAR(15),
    ADD COLUMN IF NOT EXISTS check_provider       VARCHAR(30),
    ADD COLUMN IF NOT EXISTS check_message        VARCHAR(300),
    ADD COLUMN IF NOT EXISTS check_name_on_record VARCHAR(200),
    ADD COLUMN IF NOT EXISTS check_name_matches   BOOLEAN,
    ADD COLUMN IF NOT EXISTS checked_at           TIMESTAMPTZ;
