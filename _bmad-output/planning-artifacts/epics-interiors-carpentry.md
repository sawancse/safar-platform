---
workflow: bmad-create-epics-and-stories
agent: John (PM) + Winston (Architect)
inputs: [prd-interiors-carpentry.md, ux-interiors-carpentry.md, architecture-interiors-carpentry.md]
date: 2026-12-15
status: ready-for-dev
---

# Epics & Stories: Interiors & Carpentry

## Epic 1: Partner types and onboarding (FR1–FR6, FR16, FR17)

### Story 1.1: New listing types + attributes (backend)

**As a** carpenter or designer, **I want** my own category with the right questions, **so that** customers can find me.

- **AC1.** V44 creates `interior_designer_attributes` and `carpenter_attributes` and seeds the commission rows.
- **AC2.** `POST /services/listings` with serviceType INTERIOR_DESIGNER or CARPENTER and typeAttributes creates a DRAFT of the right subclass. The response includes the `interiorDesigner` / `carpenter` map.
- **AC3.** New listings of both types have bookingMode REQUEST_FIRST.
- **AC4.** KYC: AADHAAR+PAN required, GST optional.
- **AC5.** Verification maps to VendorServiceType INTERIOR_DESIGNER / CARPENTER. Menu type mapping is identity.

### Story 1.2: Onboarding wizard (web)

- **AC1.** `/vendor/onboard/carpenter` and `/vendor/onboard/interior-designer` (+ aliases) render 4 steps as in the UX spec.
- **AC2.** become-a-partner shows both cards.

### Story 1.3: Copy & admin labels

- **AC1.** WhatsApp invite pitch for both types.
- **AC2.** EmailContext label, noun, tagline and team copy.
- **AC3.** Admin pages show the labels.

## Epic 2: Site visit → quote → advance (FR7–FR11, FR15)

### Story 2.1: SiteVisitRules + job capture (backend)

- **AC1.** A booking request for a site-visit type requires notes ≥ 10 chars and a valid optional `job`, stored as `md.job`.
- **AC2.** Other types ignore `job` (unchanged behaviour).

### Story 2.2: Schedule visit (backend)

- **AC1.** `POST /chef-events/{id}/vendor-visit {date,time,note}`: only the assigned vendor, only INQUIRY, only site-visit types.
- **AC2.** Sets `md.siteVisit` and respondBy = visit date + 3 days 23:59 IST. Rescheduling is allowed.
- **AC3.** Publishes `event.booking.visit.scheduled`. The customer gets an in-app notification.
- **AC4.** Booking JSON (`/chef-events/my`, `/{id}`) exposes `siteVisitDate/Time/Note` and `workStartDate`.

### Story 2.3: Quote rules (backend)

- **AC1.** Site-visit types: no 5x cap, max ₹25 L, note required when the total ≠ listed. Optional `startDate` updates eventDate and `md.workStartDate`.
- **AC2.** Other types keep the 5x cap (regression test).

### Story 2.4: Customer booking UI (web)

- **AC1.** Storefront shows "from ₹", the free-request banner, and the "Request a site visit" CTA.
- **AC2.** Book form shows the visit labels, the About-the-job card (required description) and "Send request (free)".
- **AC3.** My-bookings shows the visit status line and the type label/emoji.

### Story 2.5: Vendor booking UI (web)

- **AC1.** Vendor booking page has a Schedule site visit form (date/time/note) and shows the scheduled visit.
- **AC2.** The quote form has a work start date for site-visit types, and the note is required when the price changes.

## Epic 3: Discovery (FR12–FR14)

### Story 3.1: `/services/carpenter` landing (template + LocalVendors)

### Story 3.2: `/services/interiors` rebuilt around live vendors; register → redirect; old consultation form removed

### Story 3.3: `/services` hub "Home improvement" tiles

## Definition of done

- services-service unit tests are green. Web `npm run build` is green.
- Live smoke test: draft listing per type created → read back → deleted. Pages return 200.
- Platform and web pushed. Memory updated.
