-- When the owner last proved this email works (code or Google sign-in). NULL = never checked.
ALTER TABLE auth.users ADD COLUMN email_verified_at TIMESTAMPTZ;
UPDATE auth.users SET email_verified_at = now() WHERE google_id IS NOT NULL AND email IS NOT NULL;
