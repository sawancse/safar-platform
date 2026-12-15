---
workflow: bmad-prd
agent: John (Product Manager)
inputs: [product-brief-interiors-carpentry.md]
date: 2026-12-15
status: approved-for-architecture
next: ux-interiors-carpentry.md, architecture-interiors-carpentry.md
---

# PRD: Interior Designers & Carpenters (Home Services)

## 1. Goal

Let carpenters and interior designers onboard themselves as BhramanKaro service partners. Let customers request a site visit, get a quote after measurement, and book the job with a 10% advance. All of this reuses the services-service vendor stack (onboarding wizard, KYC, storefront, REQUEST_FIRST, Razorpay, payouts).

## 2. Decisions taken in planning

| # | Decision | Why |
|---|---|---|
| D1 | Two types: **INTERIOR_DESIGNER** and **CARPENTER** | Different customers (₹2–20 L design-build projects vs ₹2k–2 L jobs), different onboarding questions and different search intent. A firm doing both lists twice (one listing per type, as today). |
| D2 | Build on **services-service**, not on the old listing-service interiors model | The old model has 0 rows and no KYC, storefront, payment or payout. Services-service has all of these and 28 live vendors. |
| D3 | Both types default to **REQUEST_FIRST** | The price is unknown until the site is measured (same reasoning as TENT_HOUSE). |
| D4 | New **site-visit step** inside REQUEST_FIRST, only for "site-visit types" (these two) | Today the vendor must accept or decline within 12 h, which is impossible when a visit is needed first. |
| D5 | Item prices are **starting prices** ("from ₹X") for site-visit types; the quote is not capped at 5x but at an absolute **₹25 lakh** | A wardrobe listed "from ₹15,000" can legitimately be quoted at ₹1.2 L. The customer sees the quote before paying anything. |
| D6 | Advance stays at **10%**; the balance is paid after the job (existing flow) | No new payment code. Milestone billing is phase 2. |
| D7 | `/services/interiors` lists live INTERIOR_DESIGNER + CARPENTER vendors; the old "book consultation" form and designer register page are retired to the new flows | The old consultation reaches nobody today. |
| D8 | KYC: Aadhaar + PAN required, GST optional (both types) | Same as other trades. No statutory licence exists for carpenters. Designers may add a GST certificate. |
| D9 | Commission: CARPENTER 12/10/8%, INTERIOR_DESIGNER 10/8/6% (STARTER/PRO/COMMERCIAL) | Material-heavy, high-ticket work, like TENT_HOUSE (12/10/8). 18% on a ₹3 L project would push designers off-platform. Admin can change rates on the Commission page. |

## 3. Users and journeys

**J1 – Carpenter onboarding.**
1. A WhatsApp invite or the become-a-partner card leads to `/vendor/onboard/carpenter`.
2. The carpenter fills five steps: About you → Work & materials → Service area → KYC.
3. Admin verifies the listing.
4. The carpenter adds items such as "Site visit & measurement ₹199", "Wardrobe (per running ft) from ₹1,400" and "Furniture repair visit ₹499".

**J2 – Designer onboarding.** Same flow at `/vendor/onboard/interior-designer`, with design-specific questions: styles, scope, minimum budget, 3D designs, design-only vs design-and-build.

**J3 – Customer request.**
1. `/services/carpenter` or `/services/interiors` → vendor storefront → Book.
2. The customer picks items (prices shown as "from ₹X"), then gives:
   - site address
   - property type and BHK (optional)
   - a preferred visit date and time
   - a description of the work (required)
3. The customer sends the request. **Nothing is charged.**

**J4 – Vendor visit and quote.**
1. The vendor sees the request in the dashboard.
2. Within 12 h the vendor either **schedules a site visit** (date + time + optional note) or declines.
3. After the visit, the vendor **sends a quote**: total + note, plus an optional work start date. The vendor can also send a quote directly without scheduling a visit.
4. If the vendor does nothing by **3 days after the visit date**, the request auto-closes.

**J5 – Customer pays.** The customer sees the quote and the vendor's note, then pays the 10% advance. The job then follows the existing lifecycle: start-job OTP → complete → pay balance → review.

## 4. Functional requirements

### Onboarding & listing

- **FR1.** New ServiceListingType values INTERIOR_DESIGNER and CARPENTER can be created via the existing wizard and API, with type attributes:
  - **Interior designer:**
    - design_styles[]
    - services_offered[]
    - project_types[]
    - min_project_budget_rupees
    - experience_years
    - team_size
    - provides_3d_designs
    - execution_included
    - warranty_years
    - iiid_member
  - **Carpenter:**
    - work_types[]
    - materials[]
    - experience_years
    - team_size
    - has_workshop
    - does_small_repairs
    - warranty_months
- **FR2.** New listings of both types start with `bookingMode = REQUEST_FIRST`. The vendor may switch to PAY_ADVANCE, for example for fixed-price repair visits.
- **FR3.** KYC gates: AADHAAR + PAN required, GST optional.
- **FR4.** Commission rows are seeded for both types (see D9).
- **FR5.** Listing responses carry `interiorDesigner` / `carpenter` attribute maps. The vendor dashboard edit flow round-trips them.
- **FR6.** The legacy `VendorServiceType` (partner_vendors directory) gets INTERIOR_DESIGNER and CARPENTER so verification creates the partner stub that bookings need.

### Booking

- **FR7.** The storefront booking request accepts an optional `job` object for site-visit types:
  - `propertyType` ∈ {APARTMENT, INDEPENDENT_HOUSE, VILLA, OFFICE, SHOP, OTHER}
  - `bhk` 0–10
  - `workTypes[]`, at most 10, each ≤40 chars

  The server validates `job` and stores it as `md.job`. Notes are required for these types (min 10 chars).
- **FR8.** Vendor action **schedule site visit**: `POST /api/v1/chef-events/{id}/vendor-visit` with `{date, time, note}`.
  - Allowed only while the booking is INQUIRY and the assignment is ASSIGNED, and only for site-visit types.
  - Date: today to 60 days ahead. Time: HH:mm.
  - Stores `md.siteVisit {date, time, note, scheduledAt}`.
  - Extends `respondBy` to the end of visit date + 3 days (IST).
  - Can be rescheduled while still INQUIRY.
  - Publishes `event.booking.visit.scheduled`.
- **FR9.** Vendor quote (existing `vendor-accept`) for site-visit types:
  - no 5x cap; total ≤ ₹25,00,000
  - a note is **required** when the quote differs from the listed total
  - optional `startDate` (today to 365 days ahead) replaces the booking's event date, which is the work start date, and is stored as `md.workStartDate`
- **FR10.** Customer booking views show:
  - "Site visit on {date} at {time}" when scheduled
  - "Waiting for the quote" until quoted
  - then the existing "Pay advance" step

  Vendor booking views show the schedule-visit form and the quote form.
- **FR11.** Notification: the customer gets an in-app notification when the visit is scheduled. Email/SMS for this step come later, because they need a new template and DLT approval.

### Discovery

- **FR12.** `/services/carpenter` landing page uses the shared service template and lists live CARPENTER vendors.
- **FR13.** `/services/interiors`:
  - shows live INTERIOR_DESIGNER and CARPENTER vendors
  - the "Register as designer" CTA goes to `/vendor/onboard/interior-designer`
  - the old consultation form is removed
  - `/services/interiors/register` redirects to the new onboarding

  Existing projects (if any) stay readable.
- **FR14.** The `/services` hub shows tiles for Interiors and Carpenter. The become-a-partner page has cards for both.
- **FR15.** Storefront and booking pages render "from ₹X" and the "final price after site visit" copy for site-visit types.

### Admin & outreach

- **FR16.** Admin pages label both types: service listings, partner vendors, commission rates, vendor leads and invites.
- **FR17.** WhatsApp invite pitch and email copy exist for both types, so the lead finder can invite carpenters and designers.

## 5. Non-functional requirements

- **NFR1.** No change to existing types' behaviour. The 5x cap and the 12 h window stay for all other types (covered by tests).
- **NFR2.** Flyway: new migration V44 only. Never edit applied migrations.
- **NFR3.** All amounts in paise. Server-side pricing only: the browser sends item ids and qty.
- **NFR4.** Unit tests cover the visit scheduling rules, the quote cap per type, and `job` validation.
- **NFR5.** The live web keeps running in production mode (build + `npm start`).

## 6. Out of scope

Milestone payments, a BOQ/room designer, 3D uploads, a materials catalogue, warranty claims, and migrating the old listing-service interiors tables (left in place, unused).

## 7. Release

Ship order:
1. services-service (V44)
2. notification-service copy
3. web
4. admin labels (built later with the next admin deploy)

Then a live smoke test: create a draft listing of each type with a test account, read it back, delete it. After that, outreach: lead-finder invites for carpenters and designers in Bangalore and Hyderabad, as a separate request.
