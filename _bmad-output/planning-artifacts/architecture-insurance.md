---
workflow: bmad-architecture
agent: Winston (Architect)
inputs: [prd-insurance.md, services/insurance-service (as of 2026-12-16)]
date: 2026-12-16
status: draft
---

# Architecture: BhramanKaro Insurance

## 1. Starting point (what exists)

`services/insurance-service` (port 8097, schema `insurance`, Flyway V1–V3). It is **not running in prod right now.**

| Piece | State |
|---|---|
| `InsuranceProviderAdapter` (quote / comparePlans / issue / cancel) + `InsuranceProviderRegistry` | Good. Keep it as the single integration seam. |
| Adapters: `SandboxInsuranceProvider` (mock), `AggregatorInsuranceAdapter` (Riskcovry/Zopper shape, real HTTP, off), `AckoInsuranceAdapter` and `ICICILombardInsuranceAdapter` (stubs) | Only Sandbox works |
| `InsurancePolicy` (+ `booking_id`, V2), `InsuranceLead` (V3) | Keep |
| `/api/v1/insurance/marketplace/*` (products, quote, compare, buy, create-order, confirm-payment, webhook, internal/issue) | Keep. Extend. |
| booking-service: `tripProtection` flag → flat `STAY_PROTECTION` quote → issue on confirm | Rework: no booking context in the quote, and issue failures are swallowed |
| listing-service: host `insuranceEnabled` / `insuranceAmountPaise` / `insuranceType` (micro-insurance line on guest bill) | Remove or relabel (D7) |
| `CoverageType` enum already lists STAY_PROTECTION, TENANT_CONTENTS, HOME, travel types | Add EVENT_COVER, HOST_DAMAGE, BUSINESS_PROPERTY, FLIGHT_DELAY |

## 2. Target shape

```
           web checkout / My Trips / host dashboard / venue page
                              │  GET /insurance/offers?context=…
                              ▼
 booking-service ──quoteIds──► insurance-service ──► ProviderRegistry ──► XCoverAdapter
 services-service (venues)         │   ▲                                  ├► DigitAdapter
                                   │   │ Kafka                            ├► ICICILombardAdapter (event, home)
                                   │   ├─ payment.captured  → issue        ├► AggregatorAdapter (Zopper/Riskcovry)
                                   │   ├─ booking.cancelled → cancel       └► SandboxAdapter (non-prod only)
                                   │   └─ chef.booking.* / venue events
                                   ▼
             insurance.* tables: products, quotes, policies, policy_events, claims, host_covers
                                   │
                                   └─► Kafka insurance.policy.issued / .cancelled / .issue_failed / claim.updated
                                         → notification-service (email/in-app), payment-service (refund)
```

## 3. Key decisions

| # | Decision | Reason |
|---|---|---|
| A1 | **insurance-service owns all insurance logic.** Booking-service and services-service only keep `insurance_quote_ids` and the premium line. | One place for providers, compliance copy and audit. |
| A2 | **Offers API is context-driven** (`context=STAY|VENUE|SERVICE|PG|FLIGHT|STANDALONE`). The catalog decides which products apply. | One integration per checkout, no product logic in callers. |
| A3 | **Quotes are persisted** (`insurance_quotes`, 30-min TTL) with the exact premium and provider token. Booking-service re-reads the quote server-side at booking creation. | The client can't change the price, and the price is tied to that booking's amount, dates and guests. |
| A4 | **Issue on `payment.captured` (Kafka), not by booking-service calling HTTP.** Idempotency key = (booking_id, product_code). | Payment truth comes from payment-service. Retries are safe. Nothing in the booking path is blocked. |
| A5 | **Issue failure → `insurance.policy.issue_failed` → payment-service partial refund** of the premium line (D9). | The customer never pays for a policy they didn't get. |
| A6 | **`booking.cancelled` → provider cancel → refund per the provider's answer** (D10). The provider's refund amount is authoritative. | Free-look and cancel grids differ by insurer. |
| A7 | **Sandbox guard:** with the `prod` profile, the registry refuses to start if SANDBOX is enabled or `INSURANCE_INTERNAL_TOKEN` is the default. | D8. The default token `safar-internal-insurance-2026` is in the repo today. |
| A8 | **Host damage = cover records, not policies.** One `host_covers` row per eligible stay booking under the group master policy number. A monthly bordereaux CSV goes to the insurer. | This is how group schemes report. No per-booking API call is needed. |
| A9 | **Claims go to the provider API when available; otherwise an assisted admin queue.** Either way, status lives in `insurance_claims`. | XCover has claim APIs. ICICI Lombard event cover will likely be assisted at first. |
| A10 | **Money:** the premium is a separate line in the same Razorpay order. Phase 1 settlement follows the partner contract: either we remit monthly (route B with a premium-collection agreement) or Razorpay Route sends it to the partner's linked account. | No double payment step for the customer. Flexible per partner. |

## 4. Data model (insurance V4–V7)

```sql
-- V4 product catalog
insurance.products (
  code VARCHAR(40) PK,                 -- STAY_PROTECTION, EVENT_COVER, HOST_DAMAGE, …
  coverage_type VARCHAR(30) NOT NULL,
  title, short_benefits JSONB,         -- 3-4 lines for the checkout card
  attach_points VARCHAR(20)[],         -- STAY, VENUE, SERVICE, PG, FLIGHT, STANDALONE, HOST_DASHBOARD
  provider VARCHAR(20) NOT NULL,       -- XCOVER, DIGIT, ICICI_LOMBARD, AGGREGATOR, SANDBOX
  paid_by VARCHAR(10) NOT NULL,        -- CUSTOMER | PLATFORM
  min_amount_paise BIGINT, max_amount_paise BIGINT,
  cities VARCHAR(80)[], enabled BOOLEAN DEFAULT false,
  insurer_name, intermediary_name, intermediary_irdai_reg, wording_url, updated_at)

-- V5 quotes
insurance.quotes (id UUID PK, product_code, context, request_json JSONB, premium_paise, sum_insured_paise,
  provider, provider_token TEXT, expires_at, user_id, created_at)

-- V6 policies: extend insurance_policies
ALTER TABLE insurance.insurance_policies
  ADD COLUMN product_code VARCHAR(40), ADD COLUMN quote_id UUID,
  ADD COLUMN source_service VARCHAR(20),          -- BOOKING | SERVICES | STANDALONE
  ADD COLUMN idempotency_key VARCHAR(120) UNIQUE, -- bookingId:productCode
  ADD COLUMN issue_attempts INT DEFAULT 0, ADD COLUMN last_error VARCHAR(500);
insurance.policy_events (id, policy_id, type, provider_request_id, payload JSONB, created_at)  -- audit

-- V7 claims + host covers
insurance.claims (id UUID PK, claim_ref, policy_id NULL, host_cover_id NULL, claimant_user_id,
  reason, incident_date, description, amount_claimed_paise, documents TEXT[],
  status VARCHAR(20),          -- FILED, SUBMITTED, UNDER_REVIEW, APPROVED, REJECTED, PAID, WITHDRAWN
  provider_claim_id, amount_approved_paise, created_at, updated_at)
insurance.host_covers (id UUID PK, booking_id UUID UNIQUE, host_id, listing_id, master_policy_no,
  cover_from DATE, cover_to DATE, limit_paise, premium_cost_paise, reported_in_bordereaux_at)
```

booking-service V51: `insurance_quote_ids UUID[]` and `insurance_premium_paise` (keep `trip_protection_*` columns readable for old bookings).
services-service V47: the same two columns on the venue/event booking table, for EVENT_COVER.

## 5. APIs

| Method | Path | Auth | Purpose |
|---|---|---|---|
| GET | `/api/v1/insurance/offers` | public | Context offers with live quotes (FR1) |
| GET | `/api/v1/insurance/quotes/{id}` | internal token | Booking-service re-reads the premium (A3) |
| POST | `/api/v1/insurance/policies/{id}/claims` | user | File a claim (J6) |
| GET | `/api/v1/insurance/my` | user | Exists; add claims + host covers |
| POST | `/api/v1/insurance/host-covers/{bookingId}/claims` | host | Damage claim (J5) |
| GET/PATCH | `/api/v1/insurance/admin/products`, `/admin/policies`, `/admin/claims` | ADMIN | Catalog, search, claims queue |
| POST | `/api/v1/insurance/webhooks/{provider}` | provider signature | Claim/policy status pushes |

The gateway needs to route `/api/v1/insurance/offers` as public. Today the gateway has `/api/v1/insurance/**`; check how it handles auth.

## 6. Provider adapters to add

| Adapter | Products | Calls (to confirm with the partner's docs) |
|---|---|---|
| `XCoverAdapter` | STAY_PROTECTION, DOMESTIC/INTERNATIONAL_TRAVEL, cancel-for-any-reason | quote (per booking), bind/issue, cancel, claim create/status, webhook |
| `DigitAdapter` | Travel, HOME_PROPERTY (Bharat Griha Raksha), BUSINESS_PROPERTY, TENANT_CONTENTS | quote, issue, cancel/endorse, policy PDF |
| `ICICILombardInsuranceAdapter` (stub exists) | EVENT_COVER, HOME_PROPERTY | Likely assisted at first: lead → insurer quote → payment link; API later |
| `AggregatorInsuranceAdapter` (exists) | Anything the aggregator lists | Already coded; needs credentials |

Each adapter follows the existing pattern: `@ConditionalOnProperty` or an `isEnabled()` credentials gate, WebClient with an 8 s timeout, 1 retry on quote, **no retry on issue without the idempotency key**, and provider request ids logged to `policy_events`.

## 7. Flows

**Stay checkout:**
1. web → `GET /offers?context=STAY&amount&nights&guests&start&end&city` → card with quoteId.
2. web → `POST /bookings {…, insuranceQuoteIds}`. Booking-service → `GET /quotes/{id}`; it checks expiry and that the booking matches the quoted amount within ±1%, then adds the premium line.
3. Razorpay order = booking + premium. `payment.captured` → insurance-service consumer → issue (idempotent) → `insurance.policy.issued` → notification (email with certificate).
4. On failure after 3 tries → `insurance.policy.issue_failed` → payment-service refunds the premium → notify "Your booking is confirmed; protection couldn't be issued, ₹X refunded".

**Cancel:** `booking.cancelled` → for each ISSUED policy with that booking_id → `adapter.cancel()` → refund the amount from the provider → payment-service refund → `insurance.policy.cancelled`.

**Host damage:** `booking.confirmed` (stay, paid) → create a `host_covers` row (window: check-in → checkout + 14 days). Host claim → admin review → submit to the insurer (email/portal at first) → status updated by admin or webhook.

## 8. Risks

| Risk | Mitigation |
|---|---|
| A partner's API differs from our assumed shape | The adapter seam plus a sandbox certification gate (20 issues + 1 cancel) before enabling a product |
| Kafka outage (as on 12-15) delays issuance | Payment-captured consumer + hourly sweeper: paid bookings with quote ids and no policy → issue |
| Mismatch between our policies and the insurer's records | Monthly reconciliation job against the partner statement; admin report |
| Memory on this PC | insurance-service at `-Xmx128m`, like services-service; it only needs to run once a partner is live |
