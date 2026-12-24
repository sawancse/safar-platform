-- One row per payment that goes back to the customer after a service booking is cancelled.
-- The unique key means a payment can never be queued for refund twice.
CREATE TABLE IF NOT EXISTS chefs.cancellation_refunds (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id          UUID         NOT NULL,
    kind                VARCHAR(30)  NOT NULL,   -- CANCEL_ADVANCE | CANCEL_BALANCE
    razorpay_payment_id VARCHAR(100) NOT NULL,
    razorpay_order_id   VARCHAR(100),
    keep_paise          BIGINT       NOT NULL DEFAULT 0,   -- deposit inside this payment, refunded separately
    refunded_paise      BIGINT,
    status              VARCHAR(20)  NOT NULL,   -- REQUESTED | PROCESSED | FAILED
    attempts            INTEGER      NOT NULL DEFAULT 1,
    requested_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    processed_at        TIMESTAMPTZ,
    error               VARCHAR(500),
    CONSTRAINT uq_cancellation_refund UNIQUE (booking_id, kind)
);
CREATE INDEX IF NOT EXISTS idx_cancellation_refunds_status ON chefs.cancellation_refunds (status);
