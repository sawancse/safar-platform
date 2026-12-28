-- Numbers come from the database: a counter in memory starts over after a restart and
-- two running copies would hand out the same number.
CREATE SEQUENCE IF NOT EXISTS payments.host_invoice_seq;
SELECT setval('payments.host_invoice_seq', GREATEST(1, COALESCE(
    (SELECT MAX(substring(invoice_number from '([0-9]+)$')::bigint) FROM payments.host_invoices), 0) + 1), false);
