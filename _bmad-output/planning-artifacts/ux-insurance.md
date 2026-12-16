---
workflow: bmad-ux
agent: Sally (UX Designer)
inputs: [prd-insurance.md]
date: 2026-12-16
status: draft
---

# UX: BhramanKaro Insurance

Principles: **show it where the risk is, make the choice explicit, never pre-tick, keep the claim one tap away.** The checkout pattern copies what works on MakeMyTrip (a benefit card with a required Yes/No choice), without the dark patterns.

## 1. Stay checkout card (`/book/[listingId]`, `BookingPanel`)

```
┌──────────────────────────────────────────────────────────┐
│ 🛡️  Secure your stay                     ₹129 (incl. GST) │
│     for 2 guests · 3 nights                               │
│  ✓ Refund of non-refundable amount if you cancel          │
│    for illness, accident or family emergency              │
│  ✓ ₹2 lakh personal accident cover during your stay       │
│  ✓ Baggage loss up to ₹25,000                             │
│  Insured by <Insurer> · via <Intermediary> (IRDAI reg …)  │
│  View policy wording ›                                    │
│                                                           │
│  ( ) Yes, protect my stay   ( ) No, I'll take the risk    │
└──────────────────────────────────────────────────────────┘
```
- Both options start **unselected**. "Pay" is disabled with the hint "Choose whether to protect your stay" until one is picked. That is the MMT pattern, without a pre-tick.
- Price summary gets its own line: "Stay protection ₹129".
- If offers fail to load or the product is disabled for that city, the card **isn't shown** and nothing blocks payment.
- Mobile: the same card, collapsible benefits, the Yes/No as two full-width buttons.

## 2. Venue booking card (`/services/venues/[slug]` request form)

"🎉 Protect your event: cancellation, damage at venue, public liability. From ₹X for a ₹Y event (Z guests)." Same Yes/No. Also offered in My Bookings until 7 days before the event.

## 3. My Trips / booking detail (`/dashboard/bookings/[ref]`)

- **Protected** chip on the booking card.
- Policy panel: insurer, policy no., cover dates, benefits, "Download certificate", **"File a claim"** (primary button), claim timeline.
- Not protected, eligible: "Add protection · ₹129" (24 h window), opening a small Razorpay payment.

## 4. Claim flow (bottom sheet on mobile, modal on desktop)

1. What happened? Reason chips (Illness · Accident · Family emergency · Baggage lost · Other).
2. When and how much? Date + amount (prefilled with the non-refundable booking amount).
3. Documents: photo/PDF upload with a checklist per reason (e.g. doctor's certificate).
4. Review → Submit → "Claim CLM-XXXX filed. Updates in My Trips and by email."

Timeline: Filed → With insurer → Approved / Rejected → Paid, with dates.

## 5. Standalone `/insurance/travel`

- Hero: Domestic / International toggle, destination (country multi-select for international), dates, travellers' ages (chips: +Adult, +Senior 60+). CTA "See plans".
- Compare grid (reuses `/services/insurance/compare`): premium, medical sum insured, delay, baggage, CFAR badge, insurer logo, "Buy".
- Traveller details: name, DOB, passport (international), nominee. Then pay, then certificate.
- Country SEO pages later (`/insurance/travel/schengen`, `/dubai`), as MMT does.

## 6. Host side

- **Host onboarding + dashboard banner:** "Every booking includes Damage Protection up to ₹50,000, free." Link to terms.
- **Booking detail (host), after checkout:** "Report damage" (within 14 days) → photos, description, estimate → claim timeline.
- **Dashboard card "Protect your property":** property value + contents value + city, giving an indicative Bharat Griha Raksha premium. Buttons "Buy now" (when a partner API is live) or "Get a call back".
- **Listing editor:** remove the "Micro-insurance" toggle (D7), or relabel it "Damage waiver fee (not insurance)".

## 7. PG tenants

During the tenancy agreement step: "Protect your belongings: laptop, phone, luggage + liability, ₹X/month". Opt-in, billed with rent.

## 8. Admin (`admin/`)

- **Insurance → Products:** table of the catalog. Toggle enable per product / attach point / city; provider; compliance fields.
- **Insurance → Policies:** search by policy ref, booking ref or phone; status; events log.
- **Insurance → Claims:** queue with SLA (age), evidence viewer, "Submit to insurer", status update.
- **Insurance → Host damage:** covers this month, claims, cost vs commission chart.

## 9. Copy rules

- Always name the **insurer** and the **intermediary of record** with the IRDAI registration number.
- Say "cover", "protection" and "insurance" only for real insured products. The host fee (if kept) is a "damage waiver fee".
- Show premiums including GST.
- All 5 languages (en/hi/ta/bn/mr) for checkout card strings.
