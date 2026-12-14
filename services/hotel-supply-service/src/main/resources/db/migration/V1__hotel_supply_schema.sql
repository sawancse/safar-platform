-- Hotel supply (wholesale suppliers: LiteAPI first, TBO later).
-- All money in paise. See docs/architecture-hotel-supply-liteapi.md

CREATE TABLE IF NOT EXISTS hotels.hotel_bookings (
    id                          UUID PRIMARY KEY,
    booking_ref                 VARCHAR(20)  NOT NULL UNIQUE,
    user_id                     UUID         NOT NULL,
    supplier                    VARCHAR(20)  NOT NULL,
    supplier_hotel_id           VARCHAR(100) NOT NULL,
    supplier_offer_id           TEXT         NOT NULL,
    supplier_prebook_id         VARCHAR(200),
    supplier_booking_id         VARCHAR(200),
    hotel_confirmation_code     VARCHAR(200),
    hotel_name                  VARCHAR(300),
    city                        VARCHAR(120),
    room_name                   VARCHAR(300),
    board_name                  VARCHAR(120),
    checkin                     DATE         NOT NULL,
    checkout                    DATE         NOT NULL,
    rooms                       INT          NOT NULL DEFAULT 1,
    adults                      INT          NOT NULL DEFAULT 1,
    children                    INT          NOT NULL DEFAULT 0,
    refundable                  BOOLEAN,
    cancellation_policy_json    TEXT,
    holder_json                 TEXT,
    guests_json                 TEXT,
    currency                    VARCHAR(3)   NOT NULL DEFAULT 'INR',
    net_amount_paise            BIGINT       NOT NULL,
    markup_paise                BIGINT       NOT NULL,
    sell_amount_paise           BIGINT       NOT NULL,
    pay_at_hotel_paise          BIGINT       NOT NULL DEFAULT 0,
    status                      VARCHAR(30)  NOT NULL,
    price_expires_at            TIMESTAMPTZ,
    razorpay_order_id           VARCHAR(100),
    razorpay_payment_id         VARCHAR(100),
    refund_id                   VARCHAR(100),
    refund_amount_paise         BIGINT,
    supplier_cancel_fee_paise   BIGINT,
    failure_reason              TEXT,
    confirmed_at                TIMESTAMPTZ,
    cancelled_at                TIMESTAMPTZ,
    version                     BIGINT       NOT NULL DEFAULT 0,
    created_at                  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_hotel_bookings_user   ON hotels.hotel_bookings(user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_hotel_bookings_status ON hotels.hotel_bookings(status);

-- Markup rules. Most specific match wins (priority desc, then supplier/city/stars specificity).
-- No matching rule → hotels.markup.default-percent from config.
CREATE TABLE IF NOT EXISTS hotels.markup_rules (
    id              UUID PRIMARY KEY,
    supplier        VARCHAR(20),
    city            VARCHAR(120),
    min_stars       INT,
    percent         NUMERIC(5,2) NOT NULL,
    fixed_paise     BIGINT       NOT NULL DEFAULT 0,
    priority        INT          NOT NULL DEFAULT 0,
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    note            VARCHAR(300),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
