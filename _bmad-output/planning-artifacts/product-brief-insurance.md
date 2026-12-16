---
workflow: bmad-product-brief
agent: Mary (Business Analyst)
inputs: [research/insurance-api-options-2026-12-16.md, existing insurance-service code]
date: 2026-12-16
status: draft, waiting on decisions D1 and D7 in the PRD
next: prd-insurance.md
---

# Product brief: BhramanKaro Insurance (travellers, properties, events)

## Problem

Travellers on MakeMyTrip get a one-tap "secure your trip" option at checkout. BhramanKaro has none that actually works.
- `insurance-service` exists, but every real insurer adapter is off, so only the **mock Sandbox** issues "policies".
- The service is not running in production.
- Hosts can add a "micro-insurance" line item (₹150/night by default) to guest bills. **No insurer is behind it.** That is a compliance risk today.
- Hosts and PG owners have no protection against guest damage, which slows host acquisition (Airbnb uses AirCover for this).
- Families booking a ₹5–50 L wedding venue cannot insure the event.

## Vision

One protection layer across BhramanKaro, sold where the risk appears:

| Who | Product | Where it is offered |
|---|---|---|
| Traveller (stay) | **Stay Protection**: cancellation / curtailment refund, personal accident, baggage | Stay checkout, as a Yes/No card like MMT's |
| Traveller (any trip) | **Travel insurance**: domestic and international, medical, delay, baggage, passport loss | Standalone `/insurance/travel` page and the My Trips upsell |
| Event host (customer) | **Event / wedding cover**: cancellation, property damage, public liability | Venue and big service bookings (venue, tent, decor) |
| Host / PG owner | **Damage Protection**: guest-caused damage, free with every booking | Automatic. Shown on host onboarding and the dashboard. |
| Host / PG owner | **Home / business property insurance** (Bharat Griha Raksha, Sookshma Udyam) | Host dashboard "Protect your property" |
| PG tenant | **Tenant contents + liability** | PG booking / tenancy agreement |
| Everyone | Health / term / motor (already built as advisor leads) | `/services/insurance` marketplace (unchanged) |

## Who pays and how we earn

- **Paid add-ons:** stay protection, travel, event, tenant, home. The customer pays the premium. We earn commission once we have our own corporate agent licence. Until then we use a licensed partner and earn what they are allowed to pay.
- **Free benefit:** host damage protection, under a group policy we buy, funded from booking commission. It is a growth tool, not a revenue line.

## Success measures (first 90 days after go-live)

- Stay protection attach rate **≥ 8%** of eligible stay bookings (MMT-style opt-in, nothing pre-ticked).
- Event cover attach **≥ 5%** of venue bookings.
- Claims: first notice of loss filed in **< 3 minutes**. Status visible in My Trips.
- **Zero** policies sold without a real insurer and a licensed intermediary of record.

## Out of scope (for now)

- Flight insurance. Flights are switched off. The design keeps a `FLIGHT` attach point for later.
- Building our own claims adjudication. Insurers and partners decide claims; we file them and track them.
- Health / term / motor sales flows beyond today's advisor leads.

## Biggest risk

**Regulation.** Every paid product needs a licensed intermediary of record. Phase 1 therefore depends on signing a partner (route B), applying for our own licence (route A), and changing the current "micro-insurance" fee (decision D7).
