-- V56: align the day-7 coupon with the BhramanKaro brand: SAFAR500 -> BHRAMAN500.
-- Redemptions reference coupon_id, so only the code string changes. Bookings store
-- the code as text and redeem() looks it up by code at payment confirm, so carry
-- any pending bookings over too.
UPDATE bookings.coupons
   SET code = 'BHRAMAN500', updated_at = NOW()
 WHERE code = 'SAFAR500'
   AND NOT EXISTS (SELECT 1 FROM bookings.coupons WHERE code = 'BHRAMAN500');

UPDATE bookings.bookings SET coupon_code = 'BHRAMAN500' WHERE coupon_code = 'SAFAR500';
