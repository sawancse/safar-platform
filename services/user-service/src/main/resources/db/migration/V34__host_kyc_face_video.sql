-- Face video KYC: hosts can record a short live video (face + spoken
-- one-time code) instead of uploading a selfie with their ID. Admin
-- reviews it against the Aadhaar/PAN photos. The code is generated in
-- the browser at record time and stored so the reviewer can check the
-- host actually said it (proves the video is live, not a replay).
ALTER TABLE users.host_kyc
    ADD COLUMN IF NOT EXISTS face_video_url  VARCHAR(500),
    ADD COLUMN IF NOT EXISTS face_video_code VARCHAR(12);
