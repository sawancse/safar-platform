# Research: Aggregator supply (hotels, PG) and bill payments — 2026-12-14

Supports `docs/prd-supply-apis-and-bill-payments.md`. Figures come mostly from vendor and blog pages; **they are unverified and conflict**. Get each supplier's rate card before committing.

## Hotels: wholesale supplier APIs
- Model: the supplier gives a net rate; we add a markup and sell. Typical gross markup is 8–15%. Some sources say 15–22% for Indian hotels, others 10–30%.
- Expected net after Razorpay (~2% cards), GST, refunds and promos: about 5–8%.
- TBO: described as India's largest wholesaler; credit settlement; content free.
- TripJack: hotel API v3; NET vs COMMISSIONABLE per hotel; flexible markup rules. Also a flight supplier.
- RateHawk: 2.5M+ properties, 200+ sub-suppliers, net rates.
- Hotelbeds / WebBeds: global bedbanks for larger buyers.
- Deposits quoted at ₹50k–₹5L. First-time integration cost quoted at USD 30–100k (vendor claim; we have the adapter pattern in-house).

## PG / co-living
- No public listing API from Zolo or Stanza Living. Housing.com got them through BD tie-ups. PGs stay direct via the lead finder.

## Bill payments (BBPS)
- NPCI Bharat BillPay. We join as an agent institution under a BBPOU via an aggregator; no RBI licence of our own.
- Aggregators: Cashfree (recharge and bill APIs), Setu (Pine Labs), BillAvenue (AvenuesAI, RBI-licensed BBPOU), Eko, PaySprint, NxtBanking.
- Commission: utilities ~0.02–0.2% or ₹ a few per bill. Jio ~0.5–2%, Airtel/Vi ~1–3%, BSNL ~2–4%, DTH ~2–3%. Jio's own retailer app quotes a 2% base.
- Card payments can lose money, so use UPI-only or a convenience fee. It's an engagement play, not profit.

## Sources
- https://flyblaze.com/tbo-vs-tripjack-api/
- https://www.zentrumhub.com/blog/tbo-vs-hotelbeds-which-hotel-supplier-api-is-right-for-your-ota/
- https://tripjack.com/page/api-doc
- https://www.vervotech.com/hub/master-suppliers/tripjack/
- https://traveltekpro.com/tripjack-hotel-api-integration-a-beginners-guide/
- https://www.booleanbeyond.com/insights/ota-platform-development-india
- https://www.rayds.com/online-travel-business-vs-offline-travel-agency-india-2026
- https://www.adivaha.com/hotel-api.html
- https://www.zentrumhub.com/blog/ratehawk-hotel-api-guide/
- https://dmcquote.com/blog/post/hotel-wholesalers-bedbanks-b2b-portals-who-holds-the-room
- https://www.vervotech.com/hub/regional/hotel-api-india/
- https://www.altexsoft.com/blog/bed-banks/
- https://www.proptiger.com/guide/post/housing-com-enters-co-living-segment-partners-with-oyo-zolo
- https://api.coliving.com/docs
- https://nxtbanking.com/bbps-api-provider-india/
- https://en.wikipedia.org/wiki/AvenuesAI
- https://laraware.com/best-bbps-api-providers-in-india-top-bbps-api-companies/
- https://www.noblewebstudio.com/blog/bbps-api/
- https://aepsindia.com/blog/bbps/bbps-api-provider
- https://www.cashfree.com/docs/api-reference/other-apis/recharge-cou/plans/fetch-plans
- https://www.jio.com/en-in/faq/apps/jiopos-lite/what-is-the-commission-for-mobile-recharge.html
- https://traveloapi.gitbook.io/api/commission-structure/untitled-1
- https://7knetwork.com/mobile-recharge-commission-apps-in-india/
