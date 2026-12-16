---
workflow: bmad-create-epics-and-stories
agent: John (PM) + Winston (Architect)
inputs: [prd-insurance.md, architecture-insurance.md, ux-insurance.md]
date: 2026-12-16
status: draft
---

# Epics and stories: BhramanKaro Insurance

Phase 0 = code we can do now, with no partner. Phase 1+ needs a signed partner (see PRD §7).

## E0: Business and compliance (not code) · Phase 0
- E0.1 Founder decides D1 (licensing route) and D7 (micro-insurance fee).
- E0.2 **Zopper (primary, IRDAI-licensed):** ask for:
  - the API docs and sandbox keys;
  - the product list: stay/trip cancellation, domestic and international travel, ICICI Lombard event/wedding cover, Bharat Griha Raksha, tenant contents;
  - how premiums are collected (Zopper's payment link or ours, remitted to them);
  - the partner payout for a non-licensed platform;
  - claim APIs;
  - the compliance copy to show on offers.

  Cover Genius / Go Digit only as fallback.
- E0.3 Start the IRDAI corporate agent (general) application: Principal Officer, specified persons training, board-approved policy.
- E0.4 Host damage group policy tender (Digit / ICICI Lombard / Tata AIG): limit ₹50k, per-booking cost.
- E0.5 Insurance lawyer review of the checkout copy and group-policy structure.

## E1: Safety fixes in what is live · Phase 0
- E1.1 **Micro-insurance (D7):** stop adding the listing `insuranceAmountPaise` to new bookings (booking-service + BookingPanel); hide the toggle in host listing editors (or relabel per decision). Existing bookings unchanged.
- E1.2 **Sandbox guard (D8):** prod profile refuses to start with SANDBOX enabled or the default internal token; booking-service sends no `tripProtection` while insurance is disabled.
- E1.3 Remove the default `INSURANCE_INTERNAL_TOKEN` from yml (env only) in insurance-service and booking-service.

## E2: Product catalog + offers API · Phase 0
- E2.1 V4 `products` table + seed (all disabled) + admin CRUD endpoints.
- E2.2 V5 `quotes` table; `GET /offers?context=…` fans out to enabled adapters, persists quotes (30 min TTL), returns cards.
- E2.3 `GET /quotes/{id}` internal; gateway route `/insurance/offers` public.
- E2.4 Sandbox adapter prices from context (amount, nights, guests) for staging.
- Tests: catalog filtering by context/city/amount; quote expiry; price tamper rejected.

## E3: Policy lifecycle · Phase 0
- E3.1 V6 policy columns + `policy_events` audit.
- E3.2 Kafka consumer `payment.captured` → issue, idempotent by `bookingId:productCode`; 3 retries with backoff.
- E3.3 `insurance.policy.issue_failed` → payment-service premium refund + notification (D9).
- E3.4 `booking.cancelled` → provider cancel → refund → notify (D10).
- E3.5 Hourly sweeper for paid bookings with quote ids and no policy (Kafka outage safety).
- E3.6 Emails / in-app for issued, cancelled, refund, expiry.

## E4: Stay checkout (MMT card) · Phase 0 build, Phase 1 go-live
- E4.1 booking-service V51 `insurance_quote_ids`, premium line from `GET /quotes/{id}` (replace the flat `tripProtection` quote; keep old columns readable).
- E4.2 Web `SecureYourStayCard` in `/book/[listingId]` + BookingPanel price line; required Yes/No; hidden on failure.
- E4.3 My Trips policy panel + certificate + "Add protection" within 24 h.
- E4.4 i18n strings in 5 languages.

## E5: Claims hub · Phase 0 build
- E5.1 V7 `claims` table; `POST /policies/{id}/claims`; uploads via media-service.
- E5.2 Claim sheet UI (reason chips → amount → documents → review) + timeline.
- E5.3 Admin claims queue with SLA, evidence viewer, status update, "submit to insurer".
- E5.4 Provider claim API + webhook status sync (per adapter, Phase 1).

## E6: Provider adapters · Phase 1
- E6.1 **Zopper via `AggregatorInsuranceAdapter`**: map their quote / issue / cancel / claim endpoints and field names; set `AGGREGATOR_BASE_URL` / `AGGREGATOR_API_KEY` / `AGGREGATOR_PARTNER_ID`; sandbox certification 20 issues + 1 cancel/refund per product.
- E6.2 Fallbacks only if needed: `XCoverAdapter`, `DigitAdapter`.
- E6.3 ICICI Lombard event cover comes through Zopper (no direct adapter without our own licence). Until it is on the API: assisted (lead → Zopper → payment link).
- E6.4 Admin provider health page (last success, error rate, latency).

## E7: Standalone travel insurance · Phase 1
- E7.1 `/insurance/travel` search (domestic/international, dates, ages) → compare grid (reuse comparePlans) → traveller details → pay → certificate.
- E7.2 Navbar + /services/insurance entry (all 3 Navbar link sets).
- E7.3 Country landing pages (SEO), later.

## E8: Host damage protection · Phase 1
- E8.1 V7 `host_covers`; create on paid stay `booking.confirmed`.
- E8.2 Host "Report damage" flow (14 days after checkout) + guest notification.
- E8.3 Admin review + monthly bordereaux CSV to the insurer + cost dashboard.
- E8.4 Host onboarding / dashboard banner copy.

## E9: Event cover on venues · Phase 2
- E9.1 services-service V47 quote ids on venue/event bookings; premium added to the advance.
- E9.2 Venue page + request form card; My Bookings late add until event − 7 days.
- E9.3 Cancellation sync for venue bookings (lapse after 72 h, cancel).

## E10: Property and tenant insurance · Phase 2
- E10.1 Host dashboard "Protect your property" (Bharat Griha Raksha) quote + callback lead (leads table exists), then buy online when the partner API is ready.
- E10.2 PG owner business property (Sookshma Udyam) same pattern.
- E10.3 PG tenant contents cover at the agreement step, billed with rent invoices.

## E11: Own licence + direct insurers · Phase 3
- E11.1 Direct adapters (Tata AIG / Reliance / Digit) under our corporate agent code; commission tracking + monthly statements.
- E11.2 Flight delay / cancellation cover when flights return.

## Suggested order
E0 (in parallel, business) → **E1 → E2 → E3 → E5 → E4** (all Phase 0, buildable now on Sandbox in staging) → E6 + E8 + E7 as soon as a partner signs → E9, E10 → E11.
