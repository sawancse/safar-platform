-- Prices and commission an admin changed for the fixed-price pages. The standard ones are in
-- ServicePriceList; a row here replaces one. amount = paise, or 1/100 percent for kind COMMISSION.
CREATE TABLE services.fixed_price_overrides (
    kind        VARCHAR(30)  NOT NULL,
    item_key    VARCHAR(60)  NOT NULL,
    amount      BIGINT       NOT NULL CHECK (amount >= 0),
    updated_by  UUID         NOT NULL,
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (kind, item_key)
);

-- Who changed what and when; old_amount / new_amount NULL = the standard price.
CREATE TABLE services.fixed_price_changes (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    kind        VARCHAR(30)  NOT NULL,
    item_key    VARCHAR(60)  NOT NULL,
    old_amount  BIGINT,
    new_amount  BIGINT,
    changed_by  UUID         NOT NULL,
    changed_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
