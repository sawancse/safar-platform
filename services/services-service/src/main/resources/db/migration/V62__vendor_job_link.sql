-- Private job page for a vendor without a login: /job/{token}. One link per assignment.
ALTER TABLE chefs.event_booking_vendor ADD COLUMN IF NOT EXISTS job_token VARCHAR(64);
ALTER TABLE chefs.event_booking_vendor ADD COLUMN IF NOT EXISTS job_code_attempts INTEGER NOT NULL DEFAULT 0;
CREATE UNIQUE INDEX IF NOT EXISTS uq_event_booking_vendor_job_token
    ON chefs.event_booking_vendor (job_token) WHERE job_token IS NOT NULL;
