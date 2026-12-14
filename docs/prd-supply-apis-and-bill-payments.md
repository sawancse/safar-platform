# PRD: Aggregator Supply — Hotel APIs + Bill Payments (BBPS)

**Status:** Part A (hotels) is being built since 2026-12-14, starting with **LiteAPI** (no deposit). The design is in `docs/architecture-hotel-supply-liteapi.md`. Part B (bill payments) is still parked.
**Date:** 2026-12-14
**Sprint plan:** `docs/sprint-plan-supply-apis-and-bill-payments.md`
**Research notes:** `_bmad-output/research/aggregator-supply-hotels-bbps-2026-12-14.md`

---

## 1. Problem

Supply grows one vendor at a time today: the lead finder, WhatsApp invites, then the onboarding wizard. That works for PGs, homestays and event vendors, but:

- **Hotels:** a traveller searching a city with no BhramanKaro hotel finds nothing and leaves.
- **Monthly engagement:** PG tenants open the app once a month to pay rent. Nothing else brings them back.

## 2. Goals

| # | Goal | Measure |
|---|---|---|
| G1 | Every Indian city has bookable hotels on day one, through one wholesale hotel API | Search returns ≥ 20 hotels in the top 50 cities |
| G2 | Hotel bookings make money after costs | Net margin ≥ 5% per booking after the payment gateway fee, GST and refunds |
| G3 | Direct listings stay first | Our own listings (PG, homestay, local hotel) rank above API hotels when relevant |
| G4 (phase 2) | PG tenants pay rent, electricity and mobile recharge in one place | % of active tenants who pay at least one bill a month |

## 3. Non-goals

- PG and co-living APIs: none exist in India (Zolo and Stanza have no public API). PGs stay direct, via the lead finder.
- Airbnb integration (parked on 12-14 at the user's request).
- Bill payments as a profit line: margins are about 0–3%, so this is for engagement only.
- Getting our own RBI or BBPS licence. We work under an aggregator's licence.

---

## 4. Part A — Hotel supply API (priority)

### 4.1 Supplier choice

**Update 12-14:** **LiteAPI (Nuitée)** comes first. It needs no deposit and has a free sandbox. It returns net rates, and we add our own markup. TBO stays as a pluggable second supplier, switched on in config (`TBO_HOTEL_ENABLED`).

| Supplier | Strength | Notes |
|---|---|---|
| **LiteAPI** (chosen first) | No deposit, free sandbox, global and Indian hotels in one API | Books on the company card saved in their dashboard (`ACC_CREDIT_CARD`), or on wallet or credit. Never sell below their `suggestedSellingPrice`. |
| **TripJack** | Indian hotels, plus flights | One contract and one deposit could cover both. Flights are currently off (12-14), and TripJack was the interim flight pick. Per-hotel `NET` or `COMMISSIONABLE` pricing. API v3 docs are public. |
| **TBO** | India's largest wholesaler | Credit or deposit settlement, content free. An adapter skeleton already exists in flight-service (`adapter/tbo`). |
| RateHawk | Global, 200+ sub-suppliers | For international hotels later |
| Hotelbeds / WebBeds | Global bedbanks | For larger buyers. Not for now. |

**Commercials to confirm with the supplier before building:** security deposit (₹50k–₹5L quoted), settlement terms, markup rules, rate-parity limits, cancellation-policy passthrough, and GST invoicing.

### 4.2 Economics (planning numbers, unverified)

- Gross markup: 8–15% on the net rate (some sources say 15–22% for Indian hotels).
- Minus: Razorpay ~2% (cards) or less (UPI), GST on the margin, refunds and promo discounts.
- **Expected net: about 5–8% per booking.** It's a volume game against MMT and Booking.com, who sell the same rooms.

### 4.3 Product behaviour

1. **Search:** `/search` and the city pages merge direct listings and API hotels. Direct listings get a ranking boost and a "Only on BhramanKaro" badge. API hotels get a small "Partner hotel" label.
2. **Hotel page:** content from the supplier (photos, amenities, room types, cancellation policy). Prices are always quoted live.
3. **Booking flow:** search → **prebook / reprice** (re-check the price) → Razorpay payment → **book** with the supplier → voucher email. If the supplier booking fails after payment, refund automatically.
4. **Cancellation:** follow the supplier's policy, refund through the existing RefundService, and record the supplier's penalty.
5. **Markup engine:** admin-set rules by percentage or fixed amount, with overrides per city, star rating or supplier. The customer sees one final price including taxes.
6. **Universal Trip:** an API hotel booking becomes a `STAY` leg, so bundles (flight + stay + cab) work.

### 4.4 Architecture

Mirror **flight-service's adapter pattern** (`FlightProvider`, `FlightProviderAdapter`, `FlightProviderRegistry`, `ProviderBookingResult`):

```
hotel-supply-service (new module, port TBD — 8097 if free)
├── adapter/
│   ├── HotelProviderAdapter.java      search / details / prebook / book / cancel / status
│   ├── HotelProviderRegistry.java
│   ├── tripjack/TripJackHotelAdapter.java
│   └── tbo/TboHotelAdapter.java       (second supplier, later)
├── markup/MarkupRuleService.java
├── entity/
│   ├── HotelBooking                   supplier ref, net, markup, sell price, status, voucher
│   ├── HotelContentCache              static content cached 7 days (photos, amenities, geo)
│   └── MarkupRule
├── controller/HotelController, HotelAdminController
└── kafka: hotel.booking.confirmed / cancelled → booking-service (Trip leg), notification-service
```

- **Payments:** reuse payment-service (Razorpay order → capture). Settle with the supplier from the prepaid wallet or credit line. Daily reconciliation job, as in flight-service's `PaymentReconciliationJob`.
- **Search:** don't index live prices in Elasticsearch. Index static hotel content (city, geo, name, stars) so search can merge results, then fetch prices live for the visible page. (Elasticsearch is currently OFF on this PC because of memory; the search merge may need a Postgres fallback.)
- **Feature flag:** `NEXT_PUBLIC_HOTELS_API_ENABLED`, the same pattern as flights.
- Gateway route `/api/v1/hotels/**`. Admin pages: bookings, markup rules, failed bookings, reconciliation.

### 4.5 Risks

| Risk | Mitigation |
|---|---|
| Price changes between search and pay | Always prebook/reprice before payment; show the change |
| Supplier booking fails after payment | Automatic refund, plus an admin alert and retry queue |
| Thin margin wiped out by card fees | Encourage UPI; set a minimum markup floor per booking |
| Wallet runs dry and bookings fail | Low-balance alert to admin; block checkout below a threshold |
| API hotels drown out direct listings | Ranking boost and badge for direct supply (G3) |

---

## 5. Part B — Bill payments via BBPS (phase 2, engagement)

### 5.1 How it works

BBPS (NPCI Bharat BillPay) covers electricity, water, gas, broadband, postpaid, prepaid mobile, DTH, FASTag, LPG, insurance, EMIs and more. We join as an **agent institution** under a licensed operator (BBPOU) through one aggregator, with a prepaid wallet that each payment is deducted from.

| Aggregator | Notes |
|---|---|
| **Cashfree** (shortlist) | A payment gateway with recharge and bill APIs (plans, fetch, pay) |
| **Setu (Pine Labs)** (shortlist) | Developer-friendly BBPS |
| BillAvenue (AvenuesAI) | RBI-licensed BBPOU, onboards apps as agent institutions |
| Eko / PaySprint / NxtBanking | Reseller style, cheaper. Check reliability and settlement first |

### 5.2 Economics (unverified vendor figures)

| Category | Commission |
|---|---|
| Electricity / water / gas | ~0.02–0.2%, or ₹ a few per bill (often plus a ₹1–5 convenience fee) |
| Jio prepaid | ~0.5–2% |
| Airtel / Vi prepaid | ~1–3% |
| BSNL | ~2–4% |
| DTH | ~2–3% |

A card payment can lose money, so this is **UPI-only** (or carries a convenience fee). It is not a profit line.

### 5.3 Product

- "Bills & recharge" in the PG tenant dashboard, next to the rent invoice. Pay rent + electricity together.
- Save billers (consumer number), fetch the bill amount, pay, get the BBPS receipt, and see history.
- Prepaid recharge with a plan picker (fetched from the aggregator).
- Reminder notifications using existing PG billing schedulers.

### 5.4 Architecture

- A new `billpay` package. user-service or payment-service is fine, since there's no inventory.
- Entities: `SavedBiller` and `BillPayment` (BBPS txn ref, status, amount, commission).
- Flow: fetch bill → Razorpay UPI collect → pay via aggregator → poll or webhook for status → if it fails, refund.
- Compliance: show the BBPS logo and receipt format as required, and set up complaint (dispute) handling through the aggregator's API.

**Start trigger:** a few thousand monthly active PG tenants.

---

## 6. Open questions (user decisions)

1. Hotel supplier: TripJack first (one contract with flights) or TBO first?
2. Deposit budget for the supplier wallet.
3. Default markup %: start at 10%?
4. Show API hotels in the main search, or only in a separate "Hotels" tab at first?
5. Bill payments: which aggregator, and when (the engagement trigger)?
