-- Money for a cook booking that was taken in cash and recorded by an admin (same as V58 for service bookings).
ALTER TABLE chefs.chef_bookings
    ADD COLUMN IF NOT EXISTS advance_cash_at  TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS balance_cash_at  TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS cash_recorded_by UUID,
    ADD COLUMN IF NOT EXISTS cash_note        VARCHAR(300);
