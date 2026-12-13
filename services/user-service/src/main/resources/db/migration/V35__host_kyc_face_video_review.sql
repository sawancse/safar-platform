-- Admin review of the host face video, separate from the overall KYC
-- decision: PENDING when (re)recorded, then APPROVED or REJECTED by admin.
ALTER TABLE users.host_kyc
    ADD COLUMN IF NOT EXISTS face_video_status        VARCHAR(20),
    ADD COLUMN IF NOT EXISTS face_video_reviewed_at   TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS face_video_reviewed_by   UUID,
    ADD COLUMN IF NOT EXISTS face_video_reject_reason VARCHAR(500);

UPDATE users.host_kyc SET face_video_status = 'PENDING'
 WHERE face_video_url IS NOT NULL AND face_video_status IS NULL;
