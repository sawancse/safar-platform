-- UPI ID for vendors added by an admin, next to their bank fields. Encrypted: it often contains a phone number.
ALTER TABLE chefs.partner_vendors ADD COLUMN IF NOT EXISTS upi_id_enc TEXT;
