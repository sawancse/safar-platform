---
workflow: bmad-ux-design
agent: Sally (UX Designer)
inputs: [prd-interiors-carpentry.md]
date: 2026-12-15
status: approved
---

# UX Spec: Interiors & Carpentry

The guiding idea: **"Nothing is charged until you see the price."** A customer booking a carpenter fears being overcharged after the visit. Every screen should repeat that the request is free and that they approve the final quote before paying.

## 1. Onboarding wizard (reuses `/vendor/onboard/[type]`)

| Slug | Type | Hero |
|---|---|---|
| `carpenter`, `carpentry` | CARPENTER | 🪚 "Furniture, wardrobes, modular kitchens and repairs: get local jobs" |
| `interior-designer`, `interiors`, `interior` | INTERIOR_DESIGNER | 🛋️ "Home and office interiors: get project enquiries from homeowners near you" |

Steps: About you → (type step) → Service area → KYC (Aadhaar, PAN, GST optional).

The type step for **Carpenter** is "Your work". It asks:
- work types (multi-select, required): furniture making, wardrobes, modular kitchen, beds, TV units, doors/windows, partitions, false ceiling, polishing, assembly, repairs
- materials: plywood, MDF, HDHMR, solid wood, laminate, veneer, acrylic
- team size and years of experience
- own workshop? does small repair jobs? warranty in months

The type step for **Interior designer** is "Your practice". It asks:
- styles (multi-select, required)
- what you take on: full home, modular kitchen, wardrobes, living, bedroom, false ceiling, office, renovation, design consultation only
- project types: apartment, villa, office, retail
- minimum project budget in ₹
- design + execution, or design only?
- 3D designs provided? IIID member? warranty in years
- team size and years of experience

The step description suggests the items to add after approval:
- **Carpenter:** "Site visit & measurement" (₹0–299), "Wardrobe per running ft" and "Repair visit".
- **Designer:** "Design consultation" and "2BHK full interiors (from)".

## 2. Storefront (`/services/storefront/[slug]`)

- Item price reads **"from ₹14,000"** for site-visit types.
- A banner sits under the vendor header: "📏 Free request: {name} visits, measures and sends you the final price. You pay only after you accept."
- The CTA reads **"Request a site visit"** instead of "Book".

## 3. Booking form (`/services/storefront/[slug]/book`)

For site-visit types:

| Normal label | Site-visit types |
|---|---|
| "Date & time" | "When can they visit?" |
| "Date" | "Preferred visit date" |
| "Venue / delivery address" | "Site address" |
| Occasion select | hidden |
| (new) | **About the job** card: property type (select), BHK (select 1–5+), "What needs doing" chips (seeded from the vendor's work types / services), "Describe the work" textarea **required** (e.g. "Two 7-ft sliding wardrobes, laminate finish, bedroom 2") |
| Summary "Total" | "Estimated from ₹X: final price after the visit" |
| Pay button | "Send request (free)" |

## 4. Vendor booking page (`/vendor/bookings/[id]`)

The request card has three actions:
1. **Schedule site visit**: date + time + note ("I'll call 30 min before"). Once set, it shows "Visit on Tue 17 Dec, 11:00 · Reschedule".
2. **Send quote**: total ₹ + what's included (required if it differs) + work start date (optional).
3. **Decline**.

The respond-by banner reads "Schedule the visit or quote by {respondBy}". After a visit is scheduled it reads "Send the quote by {respondBy}".

## 5. Customer booking pages (`/cooks/my-bookings` & `[id]`)

| Booking stage | What the customer sees |
|---|---|
| INQUIRY, no visit scheduled | "Waiting for {vendor} to schedule a visit" |
| INQUIRY, visit scheduled | 📏 "Site visit on {date} at {time}", plus the vendor note |
| CONFIRMED (quoted) | The existing quote block (listed vs quoted, note) + "Work starts {date}" + Pay advance |

- Stage icon/label for these types: 🪚 "Carpentry" / 🛋️ "Interiors".
- In the progress strip, "Getting ready" becomes "Work in progress".

## 6. Discovery

- `/services` hub: new **"Home improvement"** row with tiles 🛋️ Interiors → `/services/interiors` and 🪚 Carpenter → `/services/carpenter`.
- `/services/interiors`:
  - Hero CTA: "Find a designer" scrolls to the live vendors list.
  - Secondary CTA: "Are you a designer? Join" → `/vendor/onboard/interior-designer`.
  - The consultation form, the static "Our Designers" (empty) list and the material catalogue are removed.
  - "How it works" becomes 3 steps: Request → Site visit & quote → Pay 10% & start.
- `/services/carpenter`: template landing (hero, gallery, how-it-works, FAQ) + LocalVendors(CARPENTER).
- become-a-partner: cards "Carpenter" and "Interior designer".
