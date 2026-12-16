---
workflow: bmad-deep-recon (technical + competitive)
date: 2026-12-16
topic: Insurance to sell on BhramanKaro: travellers, properties, events. Which APIs to integrate.
status: input for product-brief-insurance.md
---

# Insurance APIs and licensing: research summary

## 1. How the big Indian travel sites do it

| Platform | What they sell | Who is behind it |
|---|---|---|
| MakeMyTrip | Travel insurance pages (single trip, multi-trip, international by country, trip delay, baggage). Trip Money (its fintech arm) offers "cancel for any reason" protection. | The travel insurance pages feature **Tata AIG**. **Reliance General** lists MMT as a channel partner. Cancel-for-any-reason comes through **Cover Genius (XCover API)**. |
| EaseMyTrip | Embedded protection for travellers | **Cover Genius** |
| Cleartrip | Travel insurance in the booking flow | **Go Digit** (partnership since 2018) |
| IRCTC | Per-ticket personal accident cover at checkout | **Royal Sundaram**, through the INSILLION platform |

**Lesson:** the large OTAs use **two layers**. An insurer, or a licensed embedded-insurance intermediary, supplies the product and the API. The OTA embeds it at checkout and is itself registered with IRDAI to distribute it, or uses a partner that is.

## 2. Licensing: the gate before anything is sold

Selling insurance for a commission in India needs an IRDAI-registered intermediary.
- A **corporate agent** (general insurance) can tie up with **up to 9 insurers per line**: life, general and health. This rose from 3 in the 2022 amendment.
- An **insurance marketing firm** can tie up with up to 6 per line.

Three practical routes for us:

| Route | What it means | Speed | Money to us |
|---|---|---|---|
| **A. Own corporate agent (general) licence** | BhramanKaro's company registers with IRDAI. This needs a Principal Officer, certified "specified persons" and a board-approved distribution policy. | Months | Commission from insurers |
| **B. Partner as intermediary of record** | A licensed partner (an insurer's direct channel, a broker, or an embedded platform such as Cover Genius / Zopper / Riskcovry with their licensed entity) sells the policy inside our flow. | Weeks | Only what the regulation lets an unlicensed partner earn (often a fixed tech or marketing fee, **not** commission). Confirm with the partner's compliance team. |
| **C. Group (master) policy bought by us** | BhramanKaro buys one policy that covers every host or booking and gives it as a **free benefit**. Example: host damage protection, like Airbnb AirCover. | Weeks | None. It is a cost, funded from commission. |

> I'm not a lawyer. The licence status of each partner, the payout rules and the group-policy structure must be confirmed with the partner and an insurance lawyer before go-live.

## 3. API shortlist

| Provider | Type | Good for | Notes |
|---|---|---|---|
| **Cover Genius (XCover)** | Embedded-insurance platform, one API, many insurers | Stay/trip cancellation, cancel-for-any-reason, baggage, delay. **The MMT and EaseMyTrip choice.** | Best fit for "MMT-style" traveller protection. Ask about their India licensed entity and the per-booking quote/bind/cancel API. |
| **Go Digit** | Insurer with partner APIs | Domestic and international travel, Bharat Griha Raksha home insurance, shop insurance | Known API partners: Cleartrip, Flipkart, PolicyBazaar, Axis Bank. Policies can be issued, cancelled and amended by API. |
| **ICICI Lombard** | Insurer | **Wedding / event insurance** (cancellation, property damage, public liability, PA), travel, home | Event cover fits our VENUE bookings directly. Onboarding is likely B2B and assisted. |
| **Tata AIG** | Insurer | Travel (MMT's main travel underwriter), home | Direct API once we hold route A |
| **Reliance General** | Insurer | Travel (MMT channel partner) | Same as Tata AIG |
| **Acko** | Insurer, embedded-first | Micro covers in the booking flow | An adapter stub already exists |
| **Zopper / Riskcovry** | Distribution infrastructure, many insurers behind one API | One integration, many products (travel, home, device, event) | `AggregatorInsuranceAdapter` is already modelled on this shape. Check whether they are intermediary of record or tech only. |
| **INSILLION** | Insurer-side platform | High-volume per-ticket PA (IRCTC scale) | Only relevant if an insurer we sign uses it |

**Standard home policy:** IRDAI requires every general insurer to offer **Bharat Griha Raksha** (structure + contents, fire and allied perils). Digit, ICICI Lombard, Tata AIG, Bajaj, SBI General and HDFC ERGO all sell it. That makes it the safe product to offer hosts and PG owners for their property. No public partner API was found; it comes through the insurer partnership.

## 4. Recommendation

1. **Traveller protection at checkout:** Cover Genius XCover (route B) as primary, Go Digit as second.
2. **Wedding/event cover on venue bookings:** ICICI Lombard event insurance.
3. **Host damage protection:** a group policy (route C), free to hosts and funded from commission. Run a tender with Digit / ICICI Lombard / Tata AIG.
4. **Home insurance for hosts and PG owners:** Bharat Griha Raksha via Digit (lead + quote first, then API).
5. **Start route A (own corporate agent licence) now**, so commission income and direct insurer APIs open up in 3–6 months.

## Sources
- [Corporate agents can now tie up with 9 insurers (IRDAI)](https://www.compliancecalendar.in/learn/corporate-agents-can-now-tie-up-with-9-insurers-irdai)
- [Govt notifies amendments allowing increased tie-ups for corporate agents](https://business-standard.com/article/economy-policy/govt-notifies-amendments-allowing-increased-tie-ups-for-corporate-agents-122120801191_1.html)
- [IRDAI raises tie-up limits for CAs and IMFs](https://business.outlookindia.com/news/irdai-gives-nod-to-major-changes-in-insurance-industry-norms-raises-tie-up-limits-for-cas-imfs-know-more-news-240325)
- [MakeMyTrip travel insurance](https://www.makemytrip.com/travel-insurance) · [single trip](https://www.makemytrip.com/travel-insurance/single-trip)
- [Reliance General: MakeMyTrip partner page](https://www.reliancegeneral.co.in/our-partners/make-my-trip)
- [MakeMyTrip completes integration with Cover Genius](https://www.travolution.com/news/makemytrip-completes-integration-with-cover-genius-for-embedded-insurance/)
- [Trip Money partners with Cover Genius (cancel for any reason)](https://insurtech.ffnews.com/newsarticle/trip-money-partners-with-cover-genius-to-offer-cancel-for-any-reason-travel-protection)
- [EaseMyTrip teams up with Cover Genius](https://ffnews.com/newsarticle/insurtech/easemytrip-teams-up-with-cover-genius-to-offer-convenient-and-flexible-embedded-protection-to-global-travelers)
- [Royal Sundaram × IRCTC via INSILLION](https://prnewswire.com/news-releases/insillion-insurtech-platform-enables-royal-sundaram-general-insurance-to-integrate-with-indias-largest-ticketing-site-irctc-to-issue-500k-policies-per-day-302180248.html)
- [Digit × Cleartrip](https://www.business-standard.com/article/news-ani/fintech-startup-digit-insurance-partners-with-cleartrip-118021300061_1.html) · [Digit API partners (Entrepreneur)](https://www.entrepreneur.com/en-in/technology/digit-insurance-is-busting-complexity-in-insurance-with/354039)
- [Digit Bharat Griha Raksha](https://www.godigit.com/property-insurance/bharat-griha-raksha-policy) · [Bajaj Bharat Griha Raksha](https://www.bajajgeneralinsurance.com/home-insurance/bharat-griha-raksha-policy)
- [ICICI Lombard wedding insurance](https://www.icicilombard.com/business-insurance/wedding-insurance.html) · [ICICI Lombard event insurance prospectus](https://www.icicilombard.com/docs/default-source/downloads/23-prospectus---event-insurance-comercial.pdf?sfvrsn=39fd6f7f_2)
- [Zopper](https://www.zopper.com/) · [Riskcovry insurance-in-a-box (YourStory)](https://yourstory.com/2022/02/insurtech-startup-riskcovry-business-digital-needs) · [4 embedded insurance platforms in India](https://ibsintelligence.com/ibsi-news/4-embedded-insurance-platforms-transforming-the-insurtech-landscape-in-india)
