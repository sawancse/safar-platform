-- Email from the /whatsapp form: an account can't be created without one. Empty on older sign-ups.
ALTER TABLE services.whatsapp_consents ADD COLUMN IF NOT EXISTS email VARCHAR(160);
