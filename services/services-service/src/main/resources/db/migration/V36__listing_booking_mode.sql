-- How customers book a vendor's storefront:
--   PAY_ADVANCE    : customer pays the 50% advance at checkout; vendor accepts after (default, existing behaviour)
--   REQUEST_FIRST  : customer sends a request, vendor reviews / revises the quote and accepts,
--                    then the customer gets a payment link for the advance
ALTER TABLE services.service_listings
    ADD COLUMN IF NOT EXISTS booking_mode VARCHAR(20) NOT NULL DEFAULT 'PAY_ADVANCE';
