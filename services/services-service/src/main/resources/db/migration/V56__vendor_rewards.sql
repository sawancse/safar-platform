-- Vendor wallet: money we owe a vendor on top of their jobs, paid together with a normal payout.
-- Balance = sum of AVAILABLE rows. A vendor cannot load, send or withdraw it.
CREATE TABLE services.reward_rules (
    code                 VARCHAR(40)  PRIMARY KEY,
    active               BOOLEAN      NOT NULL DEFAULT FALSE,
    starts_at            TIMESTAMPTZ,                    -- set each time the offer is switched on
    valid_from           DATE,                           -- job finished on or after this day (IST); empty = no start
    valid_until          DATE,                           -- job finished on or before this day (IST); empty = no end
    amount_paise         BIGINT       NOT NULL CHECK (amount_paise > 0),
    min_booking_paise    BIGINT       NOT NULL CHECK (min_booking_paise >= 0),
    big_service_type     VARCHAR(40),                    -- this vendor type gets the bigger reward...
    big_amount_paise     BIGINT       CHECK (big_amount_paise > 0),
    big_min_booking_paise BIGINT,                        -- ...from this booking amount
    hold_days            INTEGER      NOT NULL CHECK (hold_days >= 0),
    monthly_budget_paise BIGINT       NOT NULL CHECK (monthly_budget_paise >= 0),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CHECK (valid_until >= valid_from)
);

-- Off until an admin switches it on.
INSERT INTO services.reward_rules (code, amount_paise, min_booking_paise, big_service_type, big_amount_paise,
                                   big_min_booking_paise, hold_days, monthly_budget_paise)
VALUES ('FIRST_BOOKING', 10000, 100000, 'TENT_HOUSE', 50000, 1000000, 3, 500000);

CREATE TABLE services.vendor_wallet_entries (
    id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    vendor_user_id   UUID         NOT NULL,
    rule_code        VARCHAR(40)  NOT NULL,              -- FIRST_BOOKING | REVERSAL
    unique_key       VARCHAR(120) NOT NULL UNIQUE,       -- makes a double reward impossible
    amount_paise     BIGINT       NOT NULL,              -- negative for a REVERSAL
    status           VARCHAR(12)  NOT NULL CHECK (status IN ('PENDING', 'HELD', 'AVAILABLE', 'PAID', 'REJECTED')),
    event_booking_id UUID,
    available_at     TIMESTAMPTZ  NOT NULL,
    hold_reason      VARCHAR(300),                       -- for our team only
    note             VARCHAR(300),                       -- the vendor sees this
    payout_ref       VARCHAR(60),
    paid_at          TIMESTAMPTZ,
    decided_by       UUID,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_vendor_wallet_vendor ON services.vendor_wallet_entries (vendor_user_id, created_at);
CREATE INDEX idx_vendor_wallet_status ON services.vendor_wallet_entries (status);
