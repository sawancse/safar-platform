# Architecture: Hotel Supply Service (LiteAPI first, TBO pluggable)

**Status:** Approved for build, 2026-12-14
**PRD:** `docs/prd-supply-apis-and-bill-payments.md` (Part A)
**Sprint plan:** `docs/sprint-plan-supply-apis-and-bill-payments.md`
**Research:** `_bmad-output/research/aggregator-supply-hotels-bbps-2026-12-14.md`

---

## 1. Decision summary

| # | Decision | Why |
|---|---|---|
| D1 | **LiteAPI (Nuitée) is the first supplier.** TBO comes later as a second adapter. | LiteAPI needs no deposit and has a free sandbox key. TBO and TripJack need a signed contract and a wallet deposit first. |
| D2 | **Suppliers sit behind one `HotelSupplyAdapter` interface.** Each one is switched on and off in config. | Adding TBO later means writing one adapter class and setting `TBO_HOTEL_ENABLED=true`. Controllers, booking flow, markup and payments don't change. Same pattern as flight-service's `FlightProviderAdapter`. |
| D3 | **New module `hotel-supply-service`**, port **8098**, DB schema `hotels`, gateway route `/api/v1/hotels/**`. | flight-service is switched off and has its own payment state. Port 8097 is taken by insurance-service. |
| D4 | **BhramanKaro is the merchant of record.** The guest pays us via Razorpay in INR. We pay the supplier its net rate. | One checkout across all verticals, GST invoices from us, refunds through the same Razorpay flow. LiteAPI's own payment SDK (Stripe) would put Nuitée in charge of the card payment and invoice. |
| D5 | **Fetch net rates (LiteAPI `margin: 0`) and add our own markup** with `MarkupService`. | The same markup engine works for every supplier, and TBO only gives net rates anyway. |
| D6 | **Never sell below LiteAPI's `suggestedSellingPrice` (SSP).** | LiteAPI's terms forbid selling below SSP on public channels. Sell price = max(net + markup, SSP). |
| D7 | **LiteAPI payment method is configurable; default `ACC_CREDIT_CARD`** (the company card saved in the LiteAPI dashboard). Alternatives: `WALLET` or `CREDIT`. | No deposit is needed. The company card is charged the net rate when we book. In sandbox nothing is charged. |
| D8 | **Always prebook before taking payment.** Payment is accepted only while the prebook is fresh (default 20 min). | The price can change between search and pay. Prebook locks the rate and reports price, cancellation or board changes. |
| D9 | **If the supplier booking fails after the guest paid, refund automatically.** | The guest must never pay for a room they didn't get. |

## 2. Configuration (the on/off switches)

```yaml
hotels:
  enabled: ${HOTELS_ENABLED:false}          # master switch. false = all /api/v1/hotels endpoints return 503
  primary: ${HOTEL_PRIMARY_SUPPLIER:LITEAPI}
  guest-nationality: IN
  currency: INR
  price-lock-minutes: 20
  markup:
    default-percent: ${HOTEL_MARKUP_PERCENT:10}
    min-paise: ${HOTEL_MARKUP_MIN_PAISE:15000}       # ₹150 floor per booking
  payment:
    sandbox-confirm: ${HOTEL_PAYMENT_SANDBOX_CONFIRM:false}   # DEV ONLY
  liteapi:
    enabled: ${LITEAPI_ENABLED:true}
    api-key: ${LITEAPI_API_KEY:}             # blank = adapter reports disabled
    base-url: https://api.liteapi.travel/v3.0
    book-url: https://book.liteapi.travel/v3.0
    payment-method: ${LITEAPI_PAYMENT_METHOD:ACC_CREDIT_CARD}
    timeout-seconds: 20
  tbo:
    enabled: ${TBO_HOTEL_ENABLED:false}
    username: ${TBO_HOTEL_USERNAME:}
    password: ${TBO_HOTEL_PASSWORD:}
    base-url: ${TBO_HOTEL_BASE_URL:}
```

**An adapter is active when** its `enabled` flag is true, its credentials are set, and it is implemented. `GET /api/v1/hotels/admin/suppliers` shows the state of each one.

**Search** asks every active adapter at the same time and merges the results. A failing supplier is logged and skipped, so the others still return results. **Booking** goes to the supplier named in the offer id.

## 3. Components

```
services/hotel-supply-service   (com.safar.hotels, :8098, schema hotels)
├── supplier/
│   ├── HotelSupplier.java               enum LITEAPI, TBO
│   ├── HotelSupplyAdapter.java          interface: search / hotelContent / prebook / book / cancel
│   ├── HotelSupplierRegistry.java       indexes adapters, active(), get(), parses "LITEAPI:<id>"
│   ├── HotelSupplierException.java
│   ├── model/                           supplier-neutral records (SupplierRate, PrebookResult, ...)
│   ├── liteapi/LiteApiHotelAdapter.java + LiteApiMapper.java (JSON → model, unit-tested)
│   └── tbo/TboHotelAdapter.java         stub: reports inactive until implemented
├── service/
│   ├── HotelSearchService.java          fan-out, markup, group by hotel, sort
│   ├── MarkupService.java               rules from DB + config default + floor + SSP
│   ├── HotelBookingService.java         prebook → pay → book → cancel/refund state machine
│   ├── RazorpayService.java             copy of flight-service's (order, verify, refund)
│   └── HotelEventPublisher.java         Kafka hotel.booking.confirmed / cancelled
├── entity/  HotelBooking, HotelBookingStatus, MarkupRule
├── controller/ HotelController, HotelAdminController
└── config/  HotelsProperties, SecurityConfig, JwtAuthFilter, WebClientConfig, GlobalExceptionHandler
```

## 4. Supplier interface

```java
public interface HotelSupplyAdapter {
    HotelSupplier supplier();
    boolean isActive();                                   // flag on + creds + implemented
    List<SupplierHotelRates> search(HotelSearchQuery q);  // net rates, grouped by hotel
    SupplierHotelContent content(String supplierHotelId); // photos, facilities, policies
    PrebookResult prebook(String supplierOfferId);        // locks the rate
    SupplierBookingResult book(SupplierBookRequest r);    // idempotent on clientReference
    SupplierCancelResult cancel(String supplierBookingId);
}
```

Offer ids leave the service as `"<SUPPLIER>:<supplier offer id>"`, for example `LITEAPI:GE5ESNBSGQ...`. The registry splits them to route the call.

## 5. LiteAPI mapping

| Our call | LiteAPI | Notes |
|---|---|---|
| search | `POST {base}/hotels/rates` | `cityName` + `countryCode` (or `latitude`/`longitude`/`radius`), `occupancies[{adults, children[]}]`, `currency: INR`, `guestNationality: IN`, `margin: 0`, `maxRatesPerHotel: 5`, `limit`. One offer = `roomTypes[]` (`offerId`), price = sum of `rates[].retailRate.total[0].amount`. |
| hotel names/photos for search | `GET {base}/data/hotels?hotelIds=…` | Joined by id. Cached in memory for 24 h. |
| content | `GET {base}/data/hotel?hotelId=` | Lenient parsing. |
| prebook | `POST {book}/rates/prebook` `{offerId, usePaymentSdk: false}` | Reads `prebookId`, `price`, `suggestedSellingPrice`, `priceDifferencePercent`, `cancellationChanged`, `boardChanged`. |
| book | `POST {book}/rates/book` | `{prebookId, clientReference: <our booking id>, holder, guests[{occupancyNumber,…}], payment: {method}}`. Error 4005 (duplicate reference) means it was already booked, so we fetch the booking instead of failing. |
| cancel | `PUT {book}/bookings/{bookingId}` | `status` CANCELLED or CANCELLED_WITH_CHARGES, plus `cancellation_fee` and `refund_amount`. 409 (error 40901) means the supplier refused and the booking stays confirmed. |
| auth | header `X-API-Key` | The key lives only in the git-ignored `.env`. |

**Money:** LiteAPI returns rupee decimals, which we convert to paise with `round(x × 100)`. Any currency other than INR is rejected. Taxes marked `included:false` are paid at the hotel: they're shown as "pay at hotel" and aren't charged by us.

## 6. Booking state machine

```
PRICE_CHECKED ──payment-order──► PAYMENT_PENDING ──confirm-payment (signature ok)──► PAID
      │                                │                                              │
      └─ price lock expires ──► EXPIRED ┘                                    adapter.book()
                                                                             ├─ ok ──► CONFIRMED ──cancel──► CANCELLED (refunded)
                                                                             └─ fail ─► FAILED ──auto──► REFUNDED
```

- `@Version` optimistic lock on `HotelBooking`. Two confirm-payment calls at once can't both book.
- The Razorpay order amount is set by the server from `sellAmountPaise`. The client never sends an amount.
- Cancel refund:
  - free cancellation → the full sell price;
  - partial supplier fee → sell price − fee, so the guest loses exactly the fee shown in the policy and we give up our markup;
  - supplier keeps everything (non-refundable) → 0.

  `refund_due_paise` is saved before Razorpay is called, so a failed refund can be retried by an admin.
- **Unknown supplier outcome (timeout, 5xx, lost reply) never triggers an automatic refund.**
  - On booking: look the booking up by our booking id (`clientReference`). If it's still unclear, the booking stays PAID with a reason, for an admin retry. The retry is idempotent.
  - On cancel: re-read the supplier booking. If it shows cancelled but the fee is unknown, the booking becomes CANCELLED with no automatic refund and a note for the admin.
- **Lost confirm-payment** (tab closed after paying):
  - "Pay" again reuses the open Razorpay order and first checks it for a captured payment.
  - A 5-minute job checks open orders from the last 24 h and finishes or refunds any paid ones.
  - Admins have a "Check payment" action.
- The gateway route `/api/v1/hotels/**` has a 60 s response timeout (the global one is 15 s).
- Kafka (best effort, never blocks the booking): `hotel.booking.confirmed` and `hotel.booking.cancelled` with the booking JSON. Consumers come in a later story: booking-service STAY trip leg, notification-service voucher email.

## 7. API

| Method | Path | Auth |
|---|---|---|
| GET | `/api/v1/hotels/search?city=&checkin=&checkout=&adults=&rooms=&childrenAges=&stars=` | public |
| GET | `/api/v1/hotels/content/{supplier}/{hotelId}` | public |
| POST | `/api/v1/hotels/prebook` `{offerId, checkin, checkout, adults, rooms, hotelName, city}` | user |
| POST | `/api/v1/hotels/bookings/{id}/payment-order` `{holder, guests[]}` | owner |
| POST | `/api/v1/hotels/bookings/{id}/confirm-payment` `{razorpayOrderId, razorpayPaymentId, razorpaySignature}` | owner |
| POST | `/api/v1/hotels/bookings/{id}/cancel` | owner |
| GET | `/api/v1/hotels/bookings/my`, `/api/v1/hotels/bookings/{id}` | owner |
| GET | `/api/v1/hotels/admin/suppliers` | admin |
| GET | `/api/v1/hotels/admin/bookings?status=` | admin |
| GET/POST/DELETE | `/api/v1/hotels/admin/markup-rules` | admin |

## 8. Stories

| Story | Scope | State |
|---|---|---|
| H-1 | Module skeleton, config, security, gateway route, run script | this build |
| H-2 | Adapter interface + registry + config switches | this build |
| H-3 | LiteAPI adapter: search, content, prebook, book, cancel | this build (sandbox key needed to run live) |
| H-4 | MarkupService + `markup_rules` + admin CRUD | this build |
| H-5 | Booking state machine + Razorpay + auto-refund + cancel | this build |
| H-6 | TBO hotel adapter stub (inactive) | this build; real mapping when TBO creds arrive |
| H-7 | Web: `/hotels` search, hotel page, checkout behind `NEXT_PUBLIC_HOTELS_API_ENABLED` | next |
| H-8 | Kafka consumers: STAY trip leg + voucher email | next |
| H-9 | Admin page: suppliers, bookings, markup rules | next |
| H-10 | Daily reconciliation (our bookings vs LiteAPI vs Razorpay), GST invoice on the markup | before launch |

## 9. Risks specific to LiteAPI

| Risk | Mitigation |
|---|---|
| The company card is charged the net rate before the guest's Razorpay money settles | Book only after the signature is verified (the payment is captured). Razorpay settles T+2 while the card bill comes later, so the cash flow stays positive. |
| Indian coverage or prices are worse than MakeMyTrip | Compare in sandbox before launch: top 20 Hyderabad hotels against MMT. |
| SSP floor makes us more expensive than the OTAs | Show it in the admin margin report. Use closed-user-group pricing later if allowed. |
| Production needs a company card and a payout method in the LiteAPI dashboard | Sprint 0 task for the user. |
