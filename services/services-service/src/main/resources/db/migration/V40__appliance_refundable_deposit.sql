-- V40: Refundable security deposit on appliance rentals.
--
-- The vendor sets a deposit per item (services.service_items.deposit_paise). At booking,
-- deposit = Σ item deposit × qty, charged with the advance (advance_amount_paise includes
-- it; total_amount_paise does not). BhramanKaro holds it until the vendor confirms the
-- items came back: the vendor may keep part (with a reason, optional photo) and the rest
-- is refunded automatically to the original payment. No answer within a few days of the
-- rental ending → full refund. Cancelled after paying → full refund.
--
-- deposit_status: UNPAID (booked, advance not yet paid) → HELD (paid) →
--   REFUND_REQUESTED → REFUNDED | REFUND_FAILED, or KEPT (vendor kept all of it),
--   or VOID (cancelled before paying).

ALTER TABLE services.service_items
    ADD COLUMN IF NOT EXISTS deposit_paise BIGINT;

ALTER TABLE chefs.event_bookings
    ADD COLUMN IF NOT EXISTS deposit_paise               BIGINT,
    ADD COLUMN IF NOT EXISTS deposit_status              VARCHAR(20),
    ADD COLUMN IF NOT EXISTS deposit_kept_paise          BIGINT,
    ADD COLUMN IF NOT EXISTS deposit_kept_reason         VARCHAR(500),
    ADD COLUMN IF NOT EXISTS deposit_photo_url           TEXT,
    ADD COLUMN IF NOT EXISTS deposit_returned_at         TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS deposit_refund_paise        BIGINT,
    ADD COLUMN IF NOT EXISTS deposit_refund_requested_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS deposit_refund_attempts     INT,
    ADD COLUMN IF NOT EXISTS deposit_refunded_at         TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS deposit_refund_error        VARCHAR(500),
    ADD COLUMN IF NOT EXISTS deposit_adjust_paise        BIGINT,
    ADD COLUMN IF NOT EXISTS deposit_adjust_note         VARCHAR(500),
    ADD COLUMN IF NOT EXISTS deposit_adjust_status       VARCHAR(20);

CREATE INDEX IF NOT EXISTS idx_event_bookings_deposit_status
    ON chefs.event_bookings(deposit_status) WHERE deposit_status IS NOT NULL;
