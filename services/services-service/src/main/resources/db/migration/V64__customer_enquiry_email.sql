-- Optional email on the "Tell us what you need" form.
ALTER TABLE services.customer_enquiries ADD COLUMN IF NOT EXISTS email VARCHAR(160);
