-- One row per reminder sent, written before sending: a restart can't send the same one twice.
CREATE TABLE IF NOT EXISTS chefs.booking_reminders (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id  UUID        NOT NULL,
    kind        VARCHAR(24) NOT NULL,
    for_date    DATE        NOT NULL,   -- deadline, quote, visit or event date: a new date allows a new reminder
    sent_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_booking_reminder UNIQUE (booking_id, kind, for_date)
);
