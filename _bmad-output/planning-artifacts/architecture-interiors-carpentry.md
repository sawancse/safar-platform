---
workflow: bmad-architecture
agent: Winston (System Architect)
inputs: [prd-interiors-carpentry.md, ux-interiors-carpentry.md]
date: 2026-12-15
status: approved
---

# Architecture: Interiors & Carpentry

The principle here is boring technology: **no new service, no new table for the workflow.** Two JOINED-inheritance child tables, one new vendor action, and per-type rules in the existing storefront booking service.

## 1. Data (services-service, Flyway **V44**)

```sql
services.interior_designer_attributes (service_listing_id PK/FK → service_listings ON DELETE CASCADE,
  design_styles varchar(40)[], services_offered varchar(40)[], project_types varchar(40)[],
  min_project_budget_rupees int, experience_years int, team_size int,
  provides_3d_designs boolean, execution_included boolean, warranty_years int, iiid_member boolean)

services.carpenter_attributes (service_listing_id PK/FK, work_types varchar(40)[], materials varchar(40)[],
  experience_years int, team_size int, has_workshop boolean, does_small_repairs boolean, warranty_months int)

INSERT commission_rate_config (CARPENTER 12/10/8, INTERIOR_DESIGNER 10/8/6 for STARTER/PRO/COMMERCIAL) ON CONFLICT DO NOTHING
```

Notes:
- There is no CHECK constraint on `service_listings.service_type` or `partner_vendors.service_type` (verified in V23–V43), so no constraint change is needed.
- Booking workflow state lives in the existing `event_bookings.menu_description` JSON (`md.job`, `md.siteVisit`, `md.workStartDate`) and in `event_booking_vendors.respond_by`. No schema change is needed for it.

## 2. Code touchpoints

### services-service

| File | Change |
|---|---|
| `entity/enums/ServiceListingType` | + INTERIOR_DESIGNER, CARPENTER |
| `entity/enums/VendorServiceType` | + INTERIOR_DESIGNER, CARPENTER |
| `entity/InteriorDesignerAttributes`, `entity/CarpenterAttributes` | new, `@DiscriminatorValue`, `@JdbcTypeCode(ARRAY)` lists |
| `service/ServiceListingService` | `entityClassFor`, `mapToVendorType`; default REQUEST_FIRST for site-visit types at create |
| `service/EventBookingService.mapListingTypeToMenuType` | identity mapping; `storefrontQuoteFields` + event JSON gain `siteVisitDate/Time/Note`, `workStartDate` |
| `dto/ServiceListingResponse` | `interiorDesigner`, `carpenter` maps |
| `config/KycGatesConfig` | AADHAAR+PAN required, GST optional |
| `service/SiteVisitRules` (new, pure static) | `isSiteVisitType(type)`, `validateJob(map)`, `visitRespondBy(date)`, `checkQuote(type, listed, total, note)`, quote caps |
| `service/StorefrontBookingService` | `book()`: validate `job` + required notes for site-visit types; `acceptRequest()`: per-type cap via SiteVisitRules + optional startDate; new `scheduleVisit()` |
| `dto/StorefrontBookingRequest` | + `Map<String,Object> job` |
| `controller/StorefrontBookingController` | `POST /chef-events/{id}/vendor-visit`; `vendor-accept` body accepts `startDate` |
| `config/KafkaTopicConfig` | topic `event.booking.visit.scheduled` |
| `service/VendorInviteService.whatsAppMessage` | pitches |

### notification-service

| File | Change |
|---|---|
| `EventBookingConsumer` | listen to `event.booking.visit.scheduled` → customer in-app notification ("Site visit on …") |
| `EmailContext` | label, noun, tagline, team copy for both types |

### Other services

- **api-gateway:** no change. POST `/chef-events/**` already requires auth; GET `/services/listings` browsing is already public.
- **admin:** type labels in CooksPage, PartnerVendorsPage, ServiceListingsPage, CommissionRatesPage, VendorLeadsPage and VendorInvitesPage.

### safar-web

| File | Change |
|---|---|
| `lib/vendor-wizard-config.ts` | INTERIOR_DESIGNER, CARPENTER configs |
| `app/vendor/onboard/[type]/page.tsx` | slug map |
| `lib/site-visit.ts` (new) | `SITE_VISIT_TYPES`, labels, property types |
| `app/services/storefront/[slug]/page.tsx`, `.../book/page.tsx` | "from ₹", banner, job card, labels, `job` in payload |
| `app/vendor/bookings/[id]/page.tsx` | schedule-visit form; startDate on quote; visit display |
| `app/cooks/my-bookings/page.tsx`, `[id]/page.tsx` | type labels/emojis, SERVICE_TYPES lists, visit status line |
| `app/vendor/dashboard/page.tsx`, `_LocalVendors.tsx`, storefront emoji maps | labels |
| `app/services/_templates.ts` + `[service]/page.tsx` VENDOR_TYPE | `carpenter` landing |
| `app/services/interiors/page.tsx` | rebuilt as vendor-list page; `register/page.tsx` → redirect |
| `app/services/page.tsx`, `app/become-a-partner/page.tsx` | tiles/cards |

## 3. Site-visit state machine (REQUEST_FIRST + site-visit type)

```
book()                         booking INQUIRY, assignment ASSIGNED, respondBy = now+12h
  │
  ├─ vendor-visit(date,time)   md.siteVisit set; respondBy = (date+3d) 23:59 IST      [repeatable while INQUIRY]
  │
  ├─ vendor-accept(total,note,startDate?)
  │                            cap: total ≤ ₹25L; note required if total ≠ listed
  │                            eventDate := startDate (if given); md.workStartDate
  │                            → booking CONFIRMED (pay link), assignment CONFIRMED   [existing path]
  ├─ vendor-decline            → booking CANCELLED                                    [existing path]
  └─ respondBy passes          releaseExpired() → booking CANCELLED                   [existing scheduler]
```

The visit date must be ≥ today (IST) and ≤ today + 60 days. If a reschedule moves the visit earlier, respondBy moves earlier with it. This is intended: respondBy always equals visit + 3 days.

## 4. Quote rules (per type)

| Type | Cap | Note |
|---|---|---|
| Site-visit types | absolute ≤ 25,00,00,000 paise (₹25 L), ≥ ₹1 | required when total ≠ listed |
| All others | ≤ 5 × listed (unchanged) | optional (unchanged) |

## 5. Tests (JUnit 5, no Spring context)

- **`SiteVisitRulesTest`:**
  - type detection
  - job validation: bad property type, bhk range, too many work types, unknown keys ignored
  - respondBy computation in IST
  - visit date bounds
  - caps per type, including the regression check that other types keep 5x
  - note-required rule
- **`StorefrontBookingService` static helpers:** `withSiteVisit` JSON merge, keeping existing keys.

## 6. Deployment

Same pattern as V43 (Makeup):
1. Build services-service and notification-service.
2. Restart each one from its run script on this PC.
3. Push platform to `safar-platform feat/scm-vendors-adapters` and web to `origin/master` (Amplify).
4. Rebuild the local prod web (`npm run build` + `npm start`) behind the tunnel.
5. Admin builds with the next admin deploy.
