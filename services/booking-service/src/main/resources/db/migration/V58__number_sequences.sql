-- Numbers come from the database: a counter in memory starts over after a restart and
-- two running copies would hand out the same number.
CREATE SEQUENCE IF NOT EXISTS bookings.tenancy_ref_seq;
SELECT setval('bookings.tenancy_ref_seq', GREATEST(1001, COALESCE(
    (SELECT MAX(substring(tenancy_ref from '([0-9]+)$')::bigint) FROM bookings.pg_tenancies), 0) + 1), false);
CREATE SEQUENCE IF NOT EXISTS bookings.tenancy_invoice_seq;
SELECT setval('bookings.tenancy_invoice_seq', GREATEST(1001, COALESCE(
    (SELECT MAX(substring(invoice_number from '([0-9]+)$')::bigint) FROM bookings.tenancy_invoices), 0) + 1), false);
CREATE SEQUENCE IF NOT EXISTS bookings.maintenance_request_seq;
SELECT setval('bookings.maintenance_request_seq', GREATEST(1001, COALESCE(
    (SELECT MAX(substring(request_number from '([0-9]+)$')::bigint) FROM bookings.maintenance_requests), 0) + 1), false);
CREATE SEQUENCE IF NOT EXISTS bookings.settlement_ref_seq;
SELECT setval('bookings.settlement_ref_seq', GREATEST(1001, COALESCE(
    (SELECT MAX(substring(settlement_ref from '([0-9]+)$')::bigint) FROM bookings.tenancy_settlements), 0) + 1), false);
