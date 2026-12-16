-- "Scan to book" QR stands for vendors, venues and stay listings (hotels, homes, PGs).
-- The printed QR points at bhramankaro.com/q/{kind}/{key}; the web server records one row per
-- scan here, then redirects to the booking page. No raw IP / user agent is stored: visitor_hash
-- is a SHA-256 of (ip, user agent, day) made by the web server, only used to count unique people.
CREATE TABLE IF NOT EXISTS services.qr_scans (
    id             UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    kind           VARCHAR(1)   NOT NULL,          -- S = service vendor / venue (vendor slug), L = stay listing (listing id)
    target_key     VARCHAR(120) NOT NULL,
    owner_user_id  UUID,                           -- vendor / host who owns the target, resolved at scan time
    visitor_hash   VARCHAR(64),
    scanned_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_qr_scans_owner  ON services.qr_scans (owner_user_id, scanned_at DESC);
CREATE INDEX IF NOT EXISTS idx_qr_scans_target ON services.qr_scans (kind, target_key, scanned_at DESC);
