-- Numbers come from the database: a counter in memory starts over after a restart and
-- two running copies would hand out the same number.
CREATE SEQUENCE IF NOT EXISTS listings.aashray_case_seq;
SELECT setval('listings.aashray_case_seq', GREATEST(1001, COALESCE(
    (SELECT MAX(substring(case_number from '([0-9]+)$')::bigint) FROM listings.aashray_cases), 0) + 1), false);
