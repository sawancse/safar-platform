-- Photos and videos a customer attaches to their review (comma-separated URLs in our media storage)
ALTER TABLE chefs.event_bookings
    ADD COLUMN IF NOT EXISTS review_photo_urls TEXT,
    ADD COLUMN IF NOT EXISTS review_video_urls TEXT;

ALTER TABLE chefs.chef_bookings
    ADD COLUMN IF NOT EXISTS review_photo_urls TEXT,
    ADD COLUMN IF NOT EXISTS review_video_urls TEXT;
