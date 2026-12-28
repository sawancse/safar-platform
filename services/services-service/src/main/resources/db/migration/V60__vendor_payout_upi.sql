-- A vendor can be paid to a UPI ID (PhonePe, Google Pay, Paytm...) instead of a bank account.
-- upi_id_enc is encrypted like the account number: UPI IDs often contain a phone number.
ALTER TABLE services.vendor_bank_accounts
    ADD COLUMN IF NOT EXISTS method     VARCHAR(10) NOT NULL DEFAULT 'BANK',
    ADD COLUMN IF NOT EXISTS upi_id_enc TEXT,
    ALTER COLUMN account_number_enc DROP NOT NULL,
    ALTER COLUMN account_last4      DROP NOT NULL,
    ALTER COLUMN ifsc               DROP NOT NULL;

ALTER TABLE services.vendor_bank_accounts
    ADD CONSTRAINT chk_vendor_payout_method CHECK (
        (method = 'BANK' AND account_number_enc IS NOT NULL AND account_last4 IS NOT NULL AND ifsc IS NOT NULL)
        OR (method = 'UPI' AND upi_id_enc IS NOT NULL));
