-- The form asks for the city and the area (or PIN code) separately. Older requests keep both in city.
ALTER TABLE services.customer_enquiries ADD COLUMN IF NOT EXISTS area varchar(80);
