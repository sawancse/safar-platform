-- Photos of rented appliances at delivery and return, and the vendor's damage claim on the deposit.
-- A claim no longer takes the money by itself: the customer agrees, or an admin decides.
-- While a claim is open chefs.event_bookings.deposit_status = 'CLAIMED'.

CREATE TABLE IF NOT EXISTS chefs.rental_photos (
    id               UUID PRIMARY KEY,
    event_booking_id UUID         NOT NULL REFERENCES chefs.event_bookings(id),
    stage            VARCHAR(10)  NOT NULL,   -- DELIVERY | RETURN
    side             VARCHAR(10)  NOT NULL,   -- VENDOR | CUSTOMER
    item_key         VARCHAR(80)  NOT NULL,
    file_key         VARCHAR(200) NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_rental_photos_booking ON chefs.rental_photos(event_booking_id);

CREATE TABLE IF NOT EXISTS chefs.rental_checks (
    event_booking_id UUID PRIMARY KEY REFERENCES chefs.event_bookings(id),
    working          BOOLEAN      NOT NULL DEFAULT FALSE,   -- the vendor showed that everything works
    delivery_note    VARCHAR(500),
    claim_status     VARCHAR(20),   -- WAITING (customer) | DISPUTED | NO_ANSWER | AGREED | DECIDED
    claim_lines      TEXT,          -- JSON: item, kind, amount, note
    claim_paise      BIGINT,
    claimed_at       TIMESTAMPTZ,
    answer_by        TIMESTAMPTZ,
    customer_note    VARCHAR(500),
    answered_at      TIMESTAMPTZ,
    decided_paise    BIGINT,
    decided_note     VARCHAR(500),
    decided_by       UUID,
    decided_at       TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS idx_rental_checks_claim ON chefs.rental_checks(claim_status) WHERE claim_status IS NOT NULL;
