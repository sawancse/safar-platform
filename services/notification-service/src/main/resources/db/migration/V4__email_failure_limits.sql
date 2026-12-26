-- One row per failed delivery (rejected at send time, or a bounce that arrived later).
CREATE TABLE notifications.email_failures (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email VARCHAR(320) NOT NULL,
    reason VARCHAR(500),
    source_ref VARCHAR(500) NOT NULL UNIQUE, -- stops one failure being counted twice
    failed_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_email_failures_email ON notifications.email_failures(email, failed_at);

-- Scheduled emails give up after a few tries instead of retrying every 5 minutes forever.
ALTER TABLE notifications.scheduled_emails
    ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN next_attempt_at TIMESTAMPTZ;
