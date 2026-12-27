-- The owner proved the address works: older failures no longer count against it.
CREATE TABLE notifications.email_confirmations (
    email VARCHAR(320) PRIMARY KEY,
    confirmed_at TIMESTAMPTZ NOT NULL
);
