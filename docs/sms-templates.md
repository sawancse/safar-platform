# MSG91 / DLT SMS templates

Status as of 2026-12-28: only the login OTP SMS is live. Every other SMS is skipped silently
until its template-id env var is set. Template text for groups A comes from the comments in
`services/notification-service/src/main/java/com/safar/notification/service/SmsService.java`;
groups B, C and D are suggested wording (variable names are fixed by the code).

**Do next:** #17 (vendor job from our team), then group A. #17 is the only automatic message that
reaches a vendor who has no login and no email address.

## How to register each template

1. **Airtel DLT portal:** register the text as Transactional under header **BHRMNK**, writing
   every `##var##` as `{#var#}`.
2. **MSG91 Flow:** create a template with the same text, keeping the `##var##` names exactly as
   below, and link the DLT template ID.
3. On the Mac, add the MSG91 template ID to `.env` as `ENV_VAR=id` (never commit `.env`), then run
   `scripts/mac/deploy.sh notification-service`.
4. Send one real SMS to your own phone, then fill in the progress table below.

Amounts are sent as plain text like "Rs 1,500" (the rupee sign forces Unicode and doubles the
cost). Variables are trimmed to 30 ASCII characters.

DLT rejects two variables separated only by punctuation (e.g. `##date##: ##items##`): put a
static word between every pair of variables.

## A. Storefront and driver — code live, only IDs missing (do first)

| # | Env var | To | Text (MSG91 form) |
|---|---|---|---|
| 1 | `MSG91_SMS_SERVICE_BOOKING_PAID_TEMPLATE` | Customer | `Payment of ##amount## received for booking ##ref## with ##vendor## on ##date##. Track it at bhramankaro.com/cooks/my-bookings - BhramanKaro` |
| 2 | `MSG91_SMS_VENDOR_NEW_BOOKING_TEMPLATE` | Vendor | `New paid booking ##ref## on ##date## for ##items##. Accept by ##deadline## at bhramankaro.com/vendor/dashboard - BhramanKaro` |
| 3 | `MSG91_SMS_VENDOR_BOOKING_REQUEST_TEMPLATE` | Vendor | `New booking request ##ref## on ##date## for ##items##. Review and accept by ##deadline## at bhramankaro.com/vendor/dashboard - BhramanKaro` |
| 4 | `MSG91_SMS_SERVICE_QUOTE_READY_TEMPLATE` | Customer | `##vendor## accepted your booking ##ref##. Pay the ##amount## advance to confirm at bhramankaro.com/cooks/my-bookings - BhramanKaro` |
| 5 | `MSG91_SMS_VENDOR_ADVANCE_RECEIVED_TEMPLATE` | Vendor | `Advance of ##amount## received for booking ##ref## on ##date##. The booking is confirmed. Details at bhramankaro.com/vendor/dashboard - BhramanKaro` |
| 6 | `MSG91_SMS_DRIVER_TRIP_BILL_TEMPLATE` | Customer | `Trip ##ref## is closed: ##km## km driven, final bill ##total##, balance due ##balance##. View or pay at bhramankaro.com/cooks/my-bookings - BhramanKaro` |
| 7 | `MSG91_SMS_REFUND_PROCESSED_TEMPLATE` | Customer | `Refund of ##amount## for booking ##ref## has been sent to your original payment method. It can take 5-7 working days to show. - BhramanKaro` |

Quick-book driver receipts reuse #1. Partner driver trips use #3–#5.

## B. PG rent — code exists, suggested wording

| # | Env var | When | Suggested text |
|---|---|---|---|
| 8 | `MSG91_SMS_RENT_ADVANCE_TEMPLATE` | 7 days before billing | `Hi ##name##, your rent of ##amount## will be billed on ##date##. Pay at bhramankaro.com - BhramanKaro` |
| 9 | `MSG91_SMS_INVOICE_TEMPLATE` | Invoice created | `Hi ##name##, rent invoice ##invoice## for ##amount## is generated, due on ##date##. Pay at bhramankaro.com - BhramanKaro` |
| 10 | `MSG91_SMS_RENT_REMINDER_TEMPLATE` | 5 days before due | `Hi ##name##, reminder: invoice ##invoice## of ##amount## is due on ##date##. Pay at bhramankaro.com - BhramanKaro` |
| 11 | `MSG91_SMS_RENT_URGENT_TEMPLATE` | 1 day before due | `Hi ##name##, your rent of ##amount## is due tomorrow, ##date##. Pay now at bhramankaro.com to avoid a late fee - BhramanKaro` |
| 12 | `MSG91_SMS_RENT_OVERDUE_TEMPLATE` | Overdue | `Hi ##name##, your rent of ##amount## is overdue and a late fee of ##penalty## has been added. Pay at bhramankaro.com - BhramanKaro` |

## C. Flights — later (flight-service not live), suggested wording

These env vars are NOT yet mapped in notification-service `application.yml`
(`msg91.sms.flight-*-template-id` keys exist in code only). Add
`${MSG91_SMS_FLIGHT_*_TEMPLATE:}` mappings before setting them.

| # | Env var | Type | Suggested text |
|---|---|---|---|
| 13 | `MSG91_SMS_FLIGHT_CONFIRMED_TEMPLATE` | Transactional | `Flight booking ##ref## confirmed: ##route## on ##date##, flight ##flight##. Details at bhramankaro.com/flights - BhramanKaro` |
| 14 | `MSG91_SMS_FLIGHT_CANCELLED_TEMPLATE` | Transactional | `Flight booking ##ref## (##route##) is cancelled. Refund of ##refund## will reach your original payment method in 5-7 working days - BhramanKaro` |
| 15 | `MSG91_SMS_FLIGHT_CHECKIN_TEMPLATE` | Transactional | `Web check-in is open for flight ##flight## (##route##), booking ##ref##. Check in at bhramankaro.com/flights - BhramanKaro` |
| 16 | `MSG91_SMS_FLIGHT_SEARCH_ABANDONED_TEMPLATE` | **Promotional** | `Still flying ##route## on ##date##? Fares from ##fare##. Book at bhramankaro.com/flights - BhramanKaro` |

#16 must be registered in DLT's promotional category, not under the BHRMNK transactional header.

## D. Vendor job from our team

| # | Env var | Sent when | Text to register |
|---|---|---|---|
| 17 | `MSG91_SMS_VENDOR_JOB_ASSIGNED_TEMPLATE` | Admin assigns a vendor | `New job ##ref## on ##date##. Address and details: https://bhramankaro.com/job/##token## - BhramanKaro` |

Transactional. Code live since 2026-12-28; only the ID is missing.

- **DLT portal text:** `New job {#var#} on {#var#}. Address and details: https://bhramankaro.com/job/{#var#} - BhramanKaro`
- **Sample:** `New job SE-ABCD1234 on 2026-12-31. Address and details: https://bhramankaro.com/job/AbCdEfGhIjKlMnOpQrStUvWx - BhramanKaro`
- Whitelist the link `https://bhramankaro.com/job/` on the DLT portal too, or operators can block the SMS.
- `##token##` is 24 characters, within the 30-character limit. It opens the vendor's private job
  page, so never use a real one in a sample or screenshot.
- In MSG91, keep link shortening and click tracking off: the link must arrive unchanged.

## Not coded yet (no SMS at all today)

- Stay booking confirmed (customer)
- Vendor listing approved
- Cook / chef booking notices

## Progress

| # | DLT ID | MSG91 ID | Env set | Tested |
|---|---|---|---|---|
| 1 | | | | |
| 2 | | | | |
| 3 | | | | |
| 4 | | | | |
| 5 | | | | |
| 6 | | | | |
| 7 | | | | |
| 8 | | | | |
| 9 | | | | |
| 10 | | | | |
| 11 | | | | |
| 12 | | | | |
| 13 | | | | |
| 14 | | | | |
| 15 | | | | |
| 16 | | | | |
| 17 | | | | |
