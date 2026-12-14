# Sprint Plan: Aggregator Supply — Hotel API + Bill Payments

**Reference:** `docs/prd-supply-apis-and-bill-payments.md`
**Date:** 2026-12-14
**Status:** Hotels started on 2026-12-14 with **LiteAPI**, which needs no deposit, so Sprint 0 shrinks to "get a LiteAPI sandbox key". Stories H-1 to H-10 are in `docs/architecture-hotel-supply-liteapi.md`. H-1 to H-6 (the backend) are built first, then H-7 to H-10. The TripJack/TBO plan below still applies when a second supplier is added.
**Estimated total:** Hotels 3 sprints (~3 weeks). Bill payments 1 sprint (later, separate).

```
Sprint 0: Commercials (user)          — supplier agreement, API keys, deposit
Sprint 1: Hotel adapter spine         — search + content + markup, behind a flag
Sprint 2: Book / pay / cancel         — money flow end-to-end in sandbox
Sprint 3: Search merge + launch       — ranking, admin, reconciliation, go live
Sprint 4 (phase 2): BBPS bill pay     — when the PG-tenant engagement trigger is met
```

---

## Sprint 0 — Commercials (blocked on user)

| # | Task | Owner |
|---|---|---|
| 0.1 | Contact TripJack and TBO B2B teams: deposit, settlement, markup rules, rate parity, GST invoicing, sandbox access | User |
| 0.2 | Pick the first supplier (recommended: TripJack, the same contract as flights) | User |
| 0.3 | Sign the agreement and get sandbox + production API keys (store only in the git-ignored `.env`) | User |
| 0.4 | Decide the default markup % and the minimum markup floor | User |

**Done when:** sandbox credentials work and the commercial terms are written down.

---

## Sprint 1 — Hotel adapter spine (~1 week)

**Goal:** search hotels in a city and see marked-up prices in admin. No customer UI yet.

| # | Task | Est. | Notes |
|---|---|---|---|
| 1.1 | New Maven module `hotel-supply-service` (port TBD), gateway route `/api/v1/hotels/**` | 0.5 d | Copy the flight-service skeleton (security, JWT filter, config) |
| 1.2 | `HotelProviderAdapter` interface + `HotelProviderRegistry` | 0.5 d | Mirror `FlightProviderAdapter` / `FlightProviderRegistry` |
| 1.3 | `TripJackHotelAdapter`: search by city/geo + dates + rooms/guests, hotel details | 2 d | API v3; map NET vs COMMISSIONABLE |
| 1.4 | V1 migration: `hotel_bookings`, `hotel_content_cache`, `markup_rules` | 0.5 d | Prices in paise |
| 1.5 | `MarkupRuleService`: % or fixed, by city / stars / supplier, with a floor | 1 d | Unit tests |
| 1.6 | Content cache (static content, 7-day TTL) | 0.5 d | |
| 1.7 | Admin: markup rules page + a "search test" page | 1 d | Ant Design |
| 1.8 | Tests: adapter contract tests with recorded sandbox responses | 0.5 d | |

**Done when:** an admin searches "Hyderabad, 2 nights, 2 adults" and sees hotels with net rate, markup and sell price.

---

## Sprint 2 — Book, pay, cancel (~1 week)

**Goal:** a sandbox booking goes end to end, with refunds when something fails.

| # | Task | Est. | Notes |
|---|---|---|---|
| 2.1 | Adapter: prebook/reprice, book, cancel, status | 1.5 d | |
| 2.2 | Booking state machine: PRICE_CHECKED → PAYMENT_PENDING → PAID → SUPPLIER_CONFIRMED / SUPPLIER_FAILED → CANCELLED / REFUNDED | 1 d | |
| 2.3 | Razorpay order + capture via payment-service; verify the signature (see the `feedback_razorpay_verify_returns_boolean` memory) | 1 d | |
| 2.4 | Automatic refund on supplier failure, using the existing RefundService | 0.5 d | |
| 2.5 | Cancellation with supplier penalty passthrough | 0.5 d | |
| 2.6 | Kafka `hotel.booking.confirmed/cancelled` → booking-service STAY leg + voucher email in notification-service | 1 d | Add the topic in KafkaTopicConfig |
| 2.7 | Web: hotel detail page, room picker, checkout (behind `NEXT_PUBLIC_HOTELS_API_ENABLED`) | 1.5 d | |
| 2.8 | Tests: state machine, refund-on-failure, markup applied exactly once | 0.5 d | |

**Done when:** sandbox book → pay → voucher → cancel → refund all pass, and a forced supplier failure refunds automatically.

---

## Sprint 3 — Search merge + launch (~1 week)

| # | Task | Est. | Notes |
|---|---|---|---|
| 3.1 | Merge API hotels into `/search` and the city pages; ranking boost for direct listings | 1.5 d | Elasticsearch is OFF on this PC, so plan a Postgres fallback |
| 3.2 | "Only on BhramanKaro" / "Partner hotel" badges | 0.3 d | |
| 3.3 | Daily reconciliation job (our bookings vs the supplier statement vs Razorpay) | 1 d | Like flight-service `PaymentReconciliationJob` |
| 3.4 | Wallet low-balance alert + checkout block below a threshold | 0.5 d | |
| 3.5 | Admin: hotel bookings list, failed-booking retry queue, margin report | 1 d | |
| 3.6 | GST invoice on the markup (payment-service `GstInvoiceService`) | 0.5 d | Confirm treatment with the CA |
| 3.7 | Production keys, small live test booking, then flip the flag | 0.5 d | Needs the user's go-ahead |

**Done when:** a live booking is confirmed and reconciled, and the margin report shows net ≥ 5%.

---

## Sprint 4 (phase 2) — BBPS bill pay (~1 week)

**Start trigger:** a few thousand monthly active PG tenants. **Blocked on:** aggregator choice (Cashfree or Setu), agent institution onboarding, wallet funding.

| # | Task | Est. | Notes |
|---|---|---|---|
| 4.1 | `BillPayAdapter` (Cashfree or Setu): billers, fetch bill, pay, status, complaint | 2 d | |
| 4.2 | Entities `SavedBiller`, `BillPayment`; migration | 0.5 d | |
| 4.3 | Flow: fetch → Razorpay UPI collect → pay → webhook/poll → refund on failure | 1 d | UPI-only (card fees exceed the commission) |
| 4.4 | Prepaid recharge plan picker | 0.5 d | |
| 4.5 | Web: "Bills & recharge" in the PG tenant dashboard next to rent | 1 d | |
| 4.6 | Reminders through the existing PG billing schedulers | 0.5 d | |
| 4.7 | BBPS branding, receipt and complaint flow compliance | 0.5 d | |

**Done when:** a tenant pays an electricity bill and a Jio recharge in production and gets BBPS receipts.
