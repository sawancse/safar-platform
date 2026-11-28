-- Direct (vendor-managed) bookings from a vendor storefront.
--
-- event_bookings.service_listing_id: set when the customer booked a specific
--   vendor's storefront; NULL for platform-managed bookings (catalog / inquiry).
-- event_booking_vendor.source: how the vendor got the job —
--   ADMIN (assigned by admin), CLAIM (self-claimed from open inquiries),
--   STOREFRONT (customer booked this vendor directly).
-- event_booking_vendor.respond_by: STOREFRONT assignments must be accepted by
--   this time, else the booking is released to the platform pool.

ALTER TABLE chefs.event_bookings
    ADD COLUMN IF NOT EXISTS service_listing_id UUID;

CREATE INDEX IF NOT EXISTS idx_event_bookings_service_listing
    ON chefs.event_bookings (service_listing_id) WHERE service_listing_id IS NOT NULL;

ALTER TABLE chefs.event_booking_vendor
    ADD COLUMN IF NOT EXISTS source VARCHAR(20) NOT NULL DEFAULT 'ADMIN',
    ADD COLUMN IF NOT EXISTS respond_by TIMESTAMPTZ;

-- Back-fill self-claims, which were tagged only via admin_notes.
UPDATE chefs.event_booking_vendor
   SET source = 'CLAIM'
 WHERE admin_notes = 'Self-claimed by vendor';

CREATE INDEX IF NOT EXISTS idx_ebv_pending_response
    ON chefs.event_booking_vendor (respond_by)
    WHERE status = 'ASSIGNED' AND respond_by IS NOT NULL;
