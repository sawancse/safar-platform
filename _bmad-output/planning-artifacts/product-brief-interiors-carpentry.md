---
workflow: bmad-product-brief
agent: Mary (Business Analyst)
project: safar-platform (BhramanKaro)
feature: Interior designers & carpenters as onboardable service partners
date: 2026-12-15
status: approved-for-planning
next: prd-interiors-carpentry.md
---

# Product Brief: Interior Designers & Carpenters

## 1. Problem

BhramanKaro hosts, PG owners and home buyers keep asking for the same thing after they list or buy a home: someone to build the wardrobes, fix the kitchen, or design the whole flat. Today the platform cannot serve that need.

- **There is no carpenter category at all.**
- **The existing "Home Interiors" page is a dead end.** It belongs to an older listing-service model (`/services/interiors`, `listings.interior_designers` and `interior_projects`). It has **0 designers, 0 projects and 0 quotes** in production. Customers who submit its consultation form reach no one.
- **Vendors who do sign up go nowhere useful.** Interior designers who register through `/services/interiors/register` end up in that old table. It has no KYC, no storefront, no bookings and no payouts. Everything the newer services-service vendor stack offers is missing there.

## 2. Opportunity

The services-service vendor stack is proven across 11 categories and 28 live listings. It already provides:

- self-onboarding wizard → KYC → admin verification
- a storefront with priced items
- **REQUEST_FIRST** booking: the customer requests, the vendor quotes, then the customer pays the advance
- Razorpay advance and balance payments, commission tiers and payouts
- the Google Places lead finder and WhatsApp invites

Interior designers and carpenters fit this stack with one real gap: **their price is only known after a site visit** (measurement, material choice).

## 3. Target users

| User | Job to be done |
|---|---|
| Homeowner / tenant / host (customer) | "Get a trusted carpenter or designer to come, measure and quote, then book them with a small advance." |
| Carpenter (solo or small team, often no website) | "Get local jobs from my phone, without paying lead-gen fees for every enquiry." |
| Interior designer / design-build firm | "Get qualified project enquiries (BHK, budget) and convert them after a site visit." |
| BhramanKaro admin | "Verify these partners like any other vendor, and earn commission on the jobs." |

## 4. Proposed solution (summary)

1. Add two new service-partner types, **INTERIOR_DESIGNER** and **CARPENTER**, to the existing services-service vendor stack. A firm that does both lists twice, the same way other vendor types already work.
2. Add a **site-visit step** to REQUEST_FIRST bookings for these types:
   1. The customer sends a request with the work needed, property type and a preferred visit date.
   2. The vendor schedules the visit.
   3. The vendor quotes after measuring.
   4. The customer pays a 10% advance.
3. Item prices are shown as **"from ₹X"** (starting prices). The final quote is not capped at 5x the listed price, as it is for event vendors.
4. Customer pages:
   - Turn `/services/interiors` into a page listing verified local designers and carpenters.
   - Add `/services/carpenter`.
   - Point every "register as designer" link to the new onboarding.

## 5. Success metrics (first 60 days)

- 30+ verified carpenters/designers across Bangalore and Hyderabad.
- 50+ site-visit requests; 30% go from request to quote, and 40% go from quote to paid advance.
- 0 requests left unanswered: the response timers auto-release them.

## 6. Out of scope (phase 2)

- **Milestone payments** for large projects (for example 10/40/40/10). Phase 1 uses advance plus balance only.
- 3D design uploads and room-by-room BOQ. The old listing-service project model stays parked.
- Material marketplace and price comparison.
- Warranty claims workflow.

## 7. Risks

| Risk | Mitigation |
|---|---|
| A vendor quotes far above the "from" price | The customer sees the quote and the vendor's note before paying, and can decline for free. Quotes over ₹25 lakh are refused. |
| The vendor goes off-platform after the visit | A small site-visit fee (optional item), reviews, and the 10% advance keep the booking on-platform. Disintermediation is accepted as the cost of phase 1. |
| Abandoned requests | The vendor has 12 h to schedule the visit, then until 3 days after the visit to quote. After that the request auto-releases. |
