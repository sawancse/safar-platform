-- "We miss you" went to every cold lead every day. Remember what was sent so it can be limited.
ALTER TABLE users.user_leads
    ADD COLUMN re_engagement_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN re_engagement_sent_at TIMESTAMPTZ;

-- Leads that are already cold have had this email daily: they have had enough.
UPDATE users.user_leads SET re_engagement_count = 3, re_engagement_sent_at = now()
WHERE segment = 'COLD' AND last_active_at < now() - interval '30 days';
