-- V54: daily call list. Until now a lead counted as "invited" once its link was made, so nobody
-- could tell who was really contacted. Every call or message is now logged with its result.

ALTER TABLE services.vendor_leads
    ADD COLUMN IF NOT EXISTS first_contacted_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS last_contacted_at  TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS last_outcome       VARCHAR(20),
    ADD COLUMN IF NOT EXISTS unanswered_count   INT NOT NULL DEFAULT 0,   -- tries in a row without an answer
    ADD COLUMN IF NOT EXISTS follow_up_on       DATE;                     -- null = nothing planned

CREATE TABLE IF NOT EXISTS services.vendor_lead_contacts (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    lead_id     UUID         NOT NULL REFERENCES services.vendor_leads(id) ON DELETE CASCADE,
    outcome     VARCHAR(20)  NOT NULL,
    note        VARCHAR(300),
    created_by  UUID,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT chk_vendor_lead_contacts_outcome CHECK (outcome IN
        ('MESSAGED','INTERESTED','CALL_BACK','NO_ANSWER','NOT_INTERESTED','WRONG_NUMBER'))
);
CREATE INDEX IF NOT EXISTS idx_vendor_lead_contacts_day ON services.vendor_lead_contacts(created_at);

-- Invites made one by one from the admin queue were messaged. The lists made in bulk on 14 December
-- (tents, makeup, mehndi, decorators) were never sent, so those leads stay "not contacted".
UPDATE services.vendor_leads
   SET first_contacted_at = invited_at, last_contacted_at = invited_at, last_outcome = 'MESSAGED',
       unanswered_count = 1, follow_up_on = CURRENT_DATE
 WHERE status = 'INVITED' AND invited_at IS NOT NULL
   AND (invited_at AT TIME ZONE 'Asia/Kolkata')::date <> DATE '2026-12-14';
