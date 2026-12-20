-- PIN code from the WhatsApp sign-up form. Null for opt-outs and for sign-ups made before the form asked for it.
ALTER TABLE services.whatsapp_consents ADD COLUMN IF NOT EXISTS pincode VARCHAR(6);
