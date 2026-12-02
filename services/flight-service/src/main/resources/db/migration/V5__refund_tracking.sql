-- Track the real Razorpay refund behind a flight refund.
ALTER TABLE flights.flight_bookings ADD COLUMN IF NOT EXISTS razorpay_refund_id VARCHAR(100);
ALTER TABLE flights.flight_bookings ADD COLUMN IF NOT EXISTS refund_error VARCHAR(500);
ALTER TABLE flights.flight_bookings ADD COLUMN IF NOT EXISTS refunded_at TIMESTAMPTZ;

-- Before this migration no refund ever reached Razorpay. Flag those rows so
-- an admin can see they still need a real refund (or none, if the payment was fake).
UPDATE flights.flight_bookings
   SET payment_status = 'REFUND_FAILED',
       refund_error   = 'Refund was never sent to Razorpay (pre-V5). Check payment and retry from admin.'
 WHERE payment_status = 'REFUND_INITIATED';
