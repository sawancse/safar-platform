-- V55: "first stay" coupons.
-- The website popup promises "10% off your first stay" and the day-7 lead email
-- promises code SAFAR500, but no matching active coupon existed (WELCOME expired
-- 2026-06-30). Adds a first-booking-only rule and creates both codes.

ALTER TABLE bookings.coupons
    ADD COLUMN IF NOT EXISTS first_booking_only BOOLEAN NOT NULL DEFAULT FALSE;

-- 10% off, max ₹1,000, once per user, only for users with no past booking.
INSERT INTO bookings.coupons (id, code, scope, discount_type, percent_off, max_discount_paise,
                              min_booking_paise, per_user_limit, first_booking_only, active, used_count,
                              description, created_at, updated_at)
VALUES (gen_random_uuid(), 'WELCOME10', 'PLATFORM', 'PERCENT', 10, 100000,
        0, 1, TRUE, TRUE, 0,
        '10% off your first stay (max ₹1,000). Website popup + welcome email.', NOW(), NOW())
ON CONFLICT (code) DO NOTHING;

-- ₹500 flat off, once per user, first booking only. Day-7 lead nurture email.
INSERT INTO bookings.coupons (id, code, scope, discount_type, flat_off_paise,
                              min_booking_paise, per_user_limit, first_booking_only, active, used_count,
                              description, created_at, updated_at)
VALUES (gen_random_uuid(), 'SAFAR500', 'PLATFORM', 'FLAT', 50000,
        0, 1, TRUE, TRUE, 0,
        '₹500 off your first stay. Day-7 lead nurture email.', NOW(), NOW())
ON CONFLICT (code) DO NOTHING;
