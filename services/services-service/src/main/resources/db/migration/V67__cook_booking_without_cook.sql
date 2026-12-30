-- A cook who can't do a cook-at-home booking is taken off it, like on event bookings,
-- until our team finds another cook. The jobs themselves live in event_booking_vendor
-- (event_booking_id = chef_bookings.id for these).
ALTER TABLE chefs.chef_bookings ALTER COLUMN chef_id DROP NOT NULL;

-- 'ADDITIONAL_PAYMENT_REQUIRED' (a paid customer adds meals) did not fit: the change always failed.
ALTER TABLE chefs.chef_bookings ALTER COLUMN payment_status TYPE VARCHAR(40);
