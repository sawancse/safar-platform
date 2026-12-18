-- Videos attached to a review, next to guest_photo_urls (comma-separated URLs)
ALTER TABLE reviews.reviews ADD COLUMN IF NOT EXISTS guest_video_urls TEXT;
