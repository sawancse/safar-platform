-- The policy the guest saw when booking: a later change by the host must not change their refund.
ALTER TABLE bookings.bookings ADD COLUMN IF NOT EXISTS cancellation_policy VARCHAR(20);

-- One row per cancelled stay whose online payment is (partly) going back to the guest.
CREATE TABLE IF NOT EXISTS bookings.booking_refunds (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id      UUID         NOT NULL UNIQUE,
    refund_percent  INTEGER      NOT NULL CHECK (refund_percent BETWEEN 0 AND 100),   -- of what was paid; a deposit always goes back in full
    rule            VARCHAR(200) NOT NULL,
    refunded_paise  BIGINT,
    status          VARCHAR(20)  NOT NULL,   -- REQUESTED | PROCESSED | NOTHING_DUE | FAILED
    attempts        INTEGER      NOT NULL DEFAULT 1,
    requested_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    processed_at    TIMESTAMPTZ,
    error           VARCHAR(500)
);
CREATE INDEX IF NOT EXISTS idx_booking_refunds_status ON bookings.booking_refunds (status);
