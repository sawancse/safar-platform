-- What we owe the guest after a cancellation, recorded before the Razorpay refund is attempted,
-- so a failed refund can be retried by an admin with the right amount.
ALTER TABLE hotels.hotel_bookings ADD COLUMN IF NOT EXISTS refund_due_paise BIGINT;

CREATE INDEX IF NOT EXISTS idx_hotel_bookings_open_orders
    ON hotels.hotel_bookings(status, price_expires_at)
    WHERE razorpay_order_id IS NOT NULL AND razorpay_payment_id IS NULL;
