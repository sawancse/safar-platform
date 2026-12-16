---
workflow: bmad-prd
agent: John (Product Manager)
inputs: [product-brief-insurance.md, research/insurance-api-options-2026-12-16.md]
date: 2026-12-16
status: approved-for-build (D1 partner route, D7 micro-insurance off, both decided 2026-12-16)
next: ux-insurance.md, architecture-insurance.md
---

# PRD: BhramanKaro Insurance (MMT-style protection for travellers, properties and events)

## 1. Goal

Let customers buy **real insurance from a real insurer**, through a licensed intermediary, at the moment they take a risk on BhramanKaro: booking a stay, a trip, a wedding venue or a PG. Give hosts free damage protection, and offer them property insurance. Build on the existing `insurance-service` rather than starting over.

## 2. Decisions

| # | Decision | Status | Why |
|---|---|---|---|
| **D1** | **Licensing route.** Phase 1 = **route B** (a licensed partner is intermediary of record), plus **route C** (a group policy for host damage). **Apply for our own IRDAI corporate agent (general) licence now** (route A). | **Decided 12-16: partner route** | Route B is the only way to sell within weeks. Route A unlocks commission and direct insurer APIs later. See research §2. |
| D2 | **Primary partner: Zopper** (IRDAI-licensed intermediary, many insurers behind one API), through the existing `AggregatorInsuranceAdapter`. Zopper is the intermediary of record for every paid product. Cover Genius XCover / Go Digit stay as fallbacks. | **Decided 12-16** | One contract and one API for stay, travel, event and home cover. No licence needed on our side (D1). |
| D3 | Event/wedding cover: **ICICI Lombard** event insurance, **sold through Zopper** if it is on their panel | Proposed: confirm with Zopper | The insurer with a named wedding product. Fits VENUE bookings. We can't sign ICICI Lombard directly without a licence. |
| D4 | Host damage protection is **free to hosts and guests**, funded by us through a group policy. Cap ₹50,000 per booking in phase 1. Tender between Digit, ICICI Lombard and Tata AIG. | Proposed | The AirCover model. A free benefit needs no distribution licence, and it helps host signups. |
| D5 | **Opt-in only.** No pre-ticked boxes. At stay checkout the guest must pick "Yes, protect" or "No, I'll risk it" before paying, as MMT does. | Proposed | Consumer-protection and IRDAI fair-selling rules. MMT-like conversion without a dark pattern. |
| D6 | **Premiums come from the insurer**, quoted live and tied to a booking (amount, nights, guests, dates, city). No fixed numbers in our code. | Proposed | Today booking-service asks for a flat STAY_PROTECTION quote with no booking details. |
| **D7** | **Host "micro-insurance" fee:** switch it off for new bookings now. Existing hosts move to free damage protection (D4). Optionally the fee becomes a **"damage waiver fee"** that is clearly not insurance. | **Decided 12-16: turned off (no relabel). Done in E1.1.** | It is a charge labelled insurance with no insurer behind it. |
| D8 | **Sandbox can never issue in production.** Prod startup fails if `SANDBOX` is enabled with `spring.profiles.active=prod`. | Proposed | The mock would otherwise "sell" fake policies for real money. |
| D9 | If the policy can't be issued after payment, **refund the premium automatically** and tell the customer. The booking itself stays confirmed. | Proposed | Today the failure is only logged: the customer pays and gets no policy. |
| D10 | **Booking cancelled → policy cancelled** via the provider, with a premium refund per the provider's free-look / cancel grid. | Proposed | Not wired today. |
| D11 | Flights: keep a `FLIGHT` attach point in the design; don't build it until flights are back on. | Proposed | Flights are off since 12-14. |

## 3. Products (phase 1 in bold)

| Code | Product | For | Attach point | Who pays | Partner |
|---|---|---|---|---|---|
| **STAY_PROTECTION** | Stay cancellation / curtailment (refunds the non-refundable part of the booking), PA during stay, baggage | Guest | Stay checkout, My Trips upsell up to 24 h after booking | Guest | XCover / Digit |
| **DOMESTIC_TRAVEL** | Medical, PA, trip delay, baggage, cancellation | Traveller | `/insurance/travel`, My Trips | Traveller | XCover / Digit |
| **INTERNATIONAL_TRAVEL** | Medical abroad, Schengen-compliant, passport loss, delay | Traveller | `/insurance/travel` | Traveller | Digit / XCover |
| **EVENT_COVER** | Wedding/event cancellation, property damage at venue, public liability, PA | Event customer | VENUE checkout + venue booking page; tent/decor bookings ≥ ₹1 L | Customer | ICICI Lombard |
| **HOST_DAMAGE** | Guest-caused damage to the host's property and contents | Host | Automatic on every paid stay booking | **BhramanKaro** (group) | Tender |
| HOME_PROPERTY | Bharat Griha Raksha: structure + contents | Host / owner | Host dashboard, listing onboarding | Host | Digit / ICICI Lombard |
| BUSINESS_PROPERTY | Bharat Sookshma Udyam Suraksha for PGs, guest houses, small hotels | PG owner / hotelier | PG dashboard | Owner | Digit / ICICI Lombard |
| TENANT_CONTENTS | Tenant belongings + liability | PG tenant | PG booking, tenancy agreement step | Tenant | Digit |
| FLIGHT_* | Delay / cancellation | Flyer | Flight checkout | Flyer | Parked (D11) |
| HEALTH / LIFE_TERM / MOTOR | Unchanged: advisor-lead marketplace | Anyone | `/services/insurance` | n/a | Existing |

## 4. User journeys

**J1: Guest adds Stay Protection (MMT-style).**
1. The `/book/[listingId]` checkout shows a "Secure your stay" card, priced live, e.g. "₹129 for 2 guests · 3 nights".
2. The card has 3–4 benefit lines, a "View policy wording" link and a required Yes / No choice.
3. Pay.
4. The policy is issued after payment capture, and the certificate is emailed and shown in My Trips.
5. If the guest cancels for a covered reason, they tap "File a claim" in My Trips (J6).

**J2: Late add.** A guest who chose No sees "Add protection" in My Trips for 24 h, if check-in is > 3 days away. It goes through a separate Razorpay payment.

**J3: Standalone travel insurance.**
1. On `/insurance/travel` the user picks domestic or international, destination, dates and travellers' ages.
2. They see a compare grid (the `comparePlans` API exists).
3. They enter traveller details (name, DOB, passport for international), pay, and get the certificate.

**J4: Event cover on a venue booking.**
1. The venue request form offers "Protect your event": cancellation and liability, priced on the event value and guest count.
2. It is bought with the advance, or afterwards from My Bookings, until 7 days before the event.

**J5: Host damage protection.**
1. Every paid stay booking automatically creates a HOST_DAMAGE cover record under the group policy.
2. Within 14 days of checkout, the host files a damage claim with photos and an estimate.
3. Admin reviews it and submits it to the insurer, who decides. The host sees the status.
4. The guest is notified and may respond.

**J6: Claim (any product).**
1. The customer opens My Trips → policy → "File a claim".
2. The form takes the reason, date, description and documents.
3. We send it to the partner's claim API, or open their claim portal with the policy number pre-filled.
4. Status is synced daily. Timeline: Filed → Under review → Approved / Rejected → Paid.

**J7: Host buys property insurance.**
1. On the host dashboard, "Protect your property" quotes Bharat Griha Raksha from property value and contents value.
2. The host buys online, or, in phase 1, requests a callback (the leads table exists).

**J8: Booking cancelled → policy follows (D10).**
1. booking-service publishes `booking.cancelled`.
2. insurance-service cancels any linked STAY_PROTECTION / EVENT_COVER policy and refunds the premium per the provider's grid.
3. If the cancellation was itself covered, the policy is kept and the guest is told to claim (J6).

## 5. Functional requirements

- **FR1 Offers API:** `GET /api/v1/insurance/offers?context=STAY|VENUE|SERVICE|PG|FLIGHT&amount=&nights=&guests=&start=&end=&city=&country=` returns eligible products with live premium, a `quoteId` valid for 30 min, benefits and a wording URL.
- **FR2 Product catalog** stored in the database and managed by admin: enable or disable per product, per attach point and per city; provider; min/max booking value.
- **FR3 Bind at payment:** the booking stores `insuranceQuoteIds[]`. The premium is part of the same Razorpay order, as a separate line. The policy is issued on `payment.captured`, idempotent per (booking, product).
- **FR4 Issue failure → auto-refund** of the premium line (D9) within 15 min of the last retry (3 retries, exponential backoff).
- **FR5 Cancel sync** on `booking.cancelled` (D10).
- **FR6 Documents:** the insurer certificate URL, plus our summary page `/insurance/policy/{ref}` (the certificate controller exists).
- **FR7 Notifications:** email + in-app on issue, cancel, claim update and expiry. SMS needs DLT templates (see project_sms_templates_needed).
- **FR8 Claims:** `insurance_claims` table, a FNOL form and an evidence upload (media-service). Push to the provider API where one exists, else assisted (admin queue).
- **FR9 Host damage:** a cover record per eligible booking, a host claim flow, admin review, and a running cost dashboard (premium paid vs claims).
- **FR10 Admin:** policies list and search, claims queue, product catalog, provider health, reconciliation (our policies vs the partner's monthly statement).
- **FR11 Compliance copy:** every offer shows the insurer name, the intermediary of record and their IRDAI registration number, plus a wording link. "Insurance is the subject matter of solicitation" appears where required.
- **FR12 Remove or relabel host micro-insurance** per D7.

## 6. Non-functional requirements

- Offer API p95 < 800 ms (provider quote cached 30 min per identical request). Checkout never blocks: if offers fail, the card is hidden.
- All money in paise. Premiums shown **GST-inclusive** (18%, as the insurer quotes).
- PII (DOB, passport) is encrypted with the existing AES-256-GCM helper and never logged.
- Internal endpoints use a non-default `INSURANCE_INTERNAL_TOKEN`; startup fails in prod if it is the default.
- Every policy keeps an audit trail of the quote, bind, issue, cancel and claim calls with provider request ids.

## 7. Phasing

| Phase | Scope | Gate |
|---|---|---|
| **0 (now, no partner needed)** | D7 micro-insurance fix; D8 sandbox guard; catalog + offers API on Sandbox in staging; issue-failure refund; cancel sync; claims table; admin pages | Code only |
| **1** | XCover (or Digit) live for STAY_PROTECTION + DOMESTIC/INTERNATIONAL travel; HOST_DAMAGE group policy | Partner contract + sandbox certification (20 issues + 1 cancel/refund) |
| **2** | EVENT_COVER (ICICI Lombard) on venues; HOME_PROPERTY / BUSINESS_PROPERTY quotes; TENANT_CONTENTS on PG | Partner contracts |
| **3** | Own corporate agent licence → direct insurer APIs (Tata AIG / Reliance / Digit), commission; flights | IRDAI registration |
