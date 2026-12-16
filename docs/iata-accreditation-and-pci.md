# IATA Accreditation + PCI DSS — Flights B2C Plan

_Decided 2026-12-03. Owner: founder. Status: not started._

## Why IATA

We dropped the consolidators (TBO, TripJack, TravClan) and Duffel as the main flight supply for B2C. The Amadeus Self-Service API was shut down on 17 July 2026, so our Amadeus adapter no longer works. Instead we will become an **IATA-accredited agent** and issue tickets ourselves.

**IATA accreditation does not come with an API.** It gives us an IATA numeric code and the right to issue tickets. Fares and ticketing still have to be contracted separately, from one of:

| Source | Notes |
|---|---|
| GDS: Amadeus Enterprise, Travelport, Sabre (India) | Ask for a "B2C OTA API" contract and per-segment pricing |
| Airline NDC direct (Air India: ndc.airindia.com) | Offers direct connect, via a GDS, or via an aggregator |
| NDC aggregator (e.g. Verteil) | One integration covers several airlines |
| IndiGo / Akasa (LCCs) | Ask their trade sales teams what access an IATA agency gets (unverified) |

Start these supplier talks **during** the IATA application. They also take weeks.

---

## Step 1 — Choose the tier: GoLite first

| | GoLite | GoStandard |
|---|---|---|
| Paying airlines | IATA EasyPay (prepaid) or customer card, no BSP cash/credit | All forms of payment, BSP credit settlement |
| Financial statements | Reportedly not required | Required |
| Bank guarantee | Reportedly none | ~₹8.4 lakh (third-party figure) |
| Application fee | ~CHF 250 (third-party figure) | ~CHF 1,500 (third-party figure) |

**Plan:** start on GoLite. The customer pays us through Razorpay, and we pay the airline through EasyPay. Move to GoStandard when volume justifies BSP credit.

> The figures above come from third-party guides. Check the current amounts on the IATA Customer Portal, India checklist **AMS-CHECKLIST-0167**.

## Step 2 — Documents

- [ ] Registered legal entity (Pvt Ltd / LLP)
- [ ] GST registration, company PAN
- [ ] Office premises proof (assume a dedicated commercial address)
- [ ] **At least 2 trained staff**: IATA/UFTAA diploma or ticketing experience. This often takes longest, so start now.
- [ ] Director KYC, bank details
- [ ] Audited financials (GoStandard only)
- [ ] Optional: Ministry of Tourism travel-agent recognition (₹1 lakh paid-up capital, 2 staff)

## Step 3 — Apply

1. Create an account on the IATA Customer Portal and run the accreditation Wizard (India → GoLite).
2. Upload the documents and pay the fee. Turnaround is typically a few weeks to a couple of months.
3. Receive the IATA numeric code and activate IATA EasyPay.

---

## Step 4 — PCI DSS (mandatory once accredited)

Airlines asked IATA to make the BSP card sales channel PCI DSS compliant. Accredited agents must therefore submit **evidence of PCI DSS compliance** to IATA.

### Our scope: SAQ A (expected)

Card details are entered only in Razorpay's hosted checkout (`checkout.razorpay.com`, both web and mobile WebView). Card data never reaches our servers, database or logs. We receive only the order id, payment id and signature. That is normally **SAQ A**, the shortest self-assessment.

> IATA's page does not name the SAQ type. Confirm SAQ A with whoever validates us.

### Steps

- [ ] Ask Razorpay for their **PCI DSS Attestation of Compliance (AOC)**. They are a Level 1 provider.
- [ ] Complete our **SAQ A** through **SecureTrust / VikingCloud PCI Manager** (IATA partner: securetrust.com/iata) or another provider (IATA lists ZeroRisk, Travelport, Ubitrak). A QSA is not needed for SAQ A.
- [ ] Submit it in the IATA Customer Portal under **IATA Accreditation & Changes → Update your PCI DSS Compliance**: select the agency code, select the PCI DSS status and attach documents, accept the T&Cs, submit.
- [ ] Renew **every year** (standard PCI practice; IATA's page doesn't state the frequency).

### ⚠️ The rule that keeps us at SAQ A

**Always collect the customer's payment through Razorpay, then pay the airline from our own funds (EasyPay).**
**Never pass a customer's card to a GDS or BSP as the form of payment to the airline.** Doing that puts card data through our systems and moves us to **SAQ D**, which has hundreds of requirements plus scans and audits. Remember this when signing GDS contracts: their booking tools often offer customer-card form of payment.

### Optional hardening before submitting (engineering)

- [ ] Content-Security-Policy on `/flights/book` (and other checkout pages), with a script allow-list
- [ ] Confirm only trusted scripts load on payment pages
- [x] HTTPS works on all domains (Cloudflare edge cert + tunnel)
- [ ] **Force HTTPS.** Checked 2026-12-03: `http://bhramankaro.com` and `http://www.bhramankaro.com` return **200 over plain HTTP** (no redirect), and there is no HSTS header. Fix in the Cloudflare dashboard → SSL/TLS → Edge Certificates: turn on **Always Use HTTPS** and **HSTS**.

---

## Engineering status (flight-service)

| Item | Status |
|---|---|
| Real Razorpay order + signature check on booking | ✅ `fd91799` (platform), `7100553` (web) |
| Booking detail owner-only (was IDOR) | ✅ `fd91799` |
| Real Razorpay refunds on all cancel/refund paths, admin retry | ✅ `7799945` (Flyway V5) |
| Razorpay webhook (paid but browser closed; refund processed/failed) | ⏳ TODO |
| Refund amount from airline fare rules | ⏳ after GDS/NDC contract |
| GDS / NDC adapter on `FlightProviderAdapter` registry | ⏳ after contract + API docs |
| Remove dead Amadeus Self-Service adapter; change default `FLIGHT_PRIMARY_PROVIDER` | ⏳ TODO |

**To go live:** set `RAZORPAY_KEY_ID` / `RAZORPAY_KEY_SECRET` for flight-service and start it (V5 runs on boot). Rebuild live web + admin. Ship a mobile EAS build. Keep `FLIGHT_PAYMENT_SANDBOX_CONFIRM` **false** in production.

## Open questions for IATA India

- Are GoLite agents with no BSP card sales exempt from PCI submission, or is a declaration still required?
- PCI submission deadline after accreditation, and renewal frequency?
- Is our own IATA accreditation enough to sell B2C via a GDS, or are there extra airline agreements (especially for LCCs)?

## Sources

- IATA PCI DSS: https://www.iata.org/en/services/finance/pci-dss
- PCI Security Standards Council: https://www.pcisecuritystandards.org/about_us/
- IATA India travel agent requirements: https://www.iata.org/en/services/travel-agency-program/accreditation-travel/country-requirements/a52w0000000fy3haaq/pax/
- IATA accreditation: https://www.iata.org/en/services/travel-agency-program/accreditation-travel/
- Air India NDC: https://ndc.airindia.com/
- Amadeus Self-Service shutdown: https://amadeus.com/en/industry-messaging/statement-regarding-amadeus-for-developers-portal
