package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.dto.EmailContext;
import com.safar.notification.service.EmailGateway;
import com.safar.notification.service.PlainMail;
import com.safar.notification.service.EmailTemplateService;
import com.safar.notification.service.InAppNotificationService;
import com.safar.notification.service.UserClient;
import com.safar.notification.service.WhatsAppService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Handles Kafka events from chef-service for BhramanKaro Cooks event booking notifications.
 * Both chef and customer receive HTML email + in-app notifications.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class EventBookingConsumer {

    private final InAppNotificationService inAppNotificationService;
    private final EmailGateway emailGateway;
    private final EmailTemplateService emailTemplateService;
    private final UserClient userClient;
    private final ObjectMapper objectMapper;
    private final WhatsAppService whatsAppService;
    private final com.safar.notification.service.SmsService smsService;

    @KafkaListener(
            topics = {"event.booking.created", "event.booking.quoted",
                      "event.booking.confirmed", "event.booking.advance.paid",
                      "event.booking.completed", "event.booking.cancelled",
                      "event.booking.settled", "event.booking.refunded",
                      "event.booking.deposit.kept", "event.booking.visit.scheduled"},
            groupId = "notification-event-group"
    )
    public void onEventBookingEvent(String message,
                                     @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        try {
            JsonNode node = objectMapper.readTree(message);
            String bookingId = txt(node, "bookingId", message.trim());
            String bookingRef = txt(node, "bookingRef", bookingId);
            String chefId = txt(node, "chefId", null);
            String customerId = txt(node, "customerId", null);
            // The producer emits "" (not null) when a booking has no chef/customer
            // account (guest leads). Normalise to null so the null-guards below hold
            // and we never call UUID.fromString("") → "Invalid UUID string".
            if (chefId != null && chefId.isBlank()) chefId = null;
            if (customerId != null && customerId.isBlank()) customerId = null;
            String chefName = txt(node, "chefName", "Chef");
            String rawCustomerName = txt(node, "customerName", "Customer");
            // The event's `customerName` holds the *guest* name the booker typed
            // (e.g. "sawan kumar" whose birthday it is), not the account holder.
            // For email greetings we want the actual account holder so the
            // greeting isn't "Hi, sawan kumar" when Gunja is the real recipient.
            String customerName = rawCustomerName;
            if (customerId != null) {
                try {
                    UserClient.UserInfo u = userClient.getUser(customerId);
                    if (u != null && u.name() != null && !u.name().isBlank()) {
                        customerName = u.name();
                    }
                } catch (Exception ignored) { /* fall back to raw name */ }
            }
            String eventType = txt(node, "eventType", "");
            String eventDate = txt(node, "eventDate", "");
            String eventTime = txt(node, "eventTime", "");
            String venueAddress = txt(node, "venueAddress", "");
            String city = txt(node, "city", "");
            String status = txt(node, "status", "");
            String serviceCategory = txt(node, "serviceCategory", "");
            String customerEmail = txt(node, "customerEmail", null);
            String customerPhone = txt(node, "customerPhone", null);
            if (customerEmail != null && customerEmail.isBlank()) customerEmail = null;
            if (customerPhone != null && customerPhone.isBlank()) customerPhone = null;
            int guestCount = node.has("guestCount") ? node.get("guestCount").asInt() : 0;
            int durationHours = node.has("durationHours") ? node.get("durationHours").asInt() : 0;
            long totalPaise = node.has("totalAmountPaise") ? node.get("totalAmountPaise").asLong() : 0;
            long advancePaise = node.has("advanceAmountPaise") ? node.get("advanceAmountPaise").asLong() : 0;
            long balancePaise = node.has("balanceAmountPaise") ? node.get("balanceAmountPaise").asLong() : 0;

            String amount = formatINR(totalPaise);

            // Direct storefront bookings (services-service StorefrontBookingService): no chefId —
            // the vendor is the listing owner, sent as vendorUserId.
            boolean storefront = "STOREFRONT".equals(txt(node, "source", ""));
            String vendorUserId = txt(node, "vendorUserId", null);
            if (vendorUserId != null && vendorUserId.isBlank()) vendorUserId = null;
            String vendorName = txt(node, "vendorName", chefName);
            java.util.Map<String, Object> extras = new java.util.HashMap<>();
            extras.put("storefront", storefront);
            extras.put("vendorName", vendorName);
            extras.put("respondBy", txt(node, "respondBy", ""));
            extras.put("itemsSummary", txt(node, "itemsSummary", ""));
            // REQUEST_FIRST: vendor reviews + accepts (maybe at a revised price) before the customer pays
            boolean requestFirst = "REQUEST_FIRST".equals(txt(node, "bookingMode", ""));
            extras.put("requestFirst", requestFirst);
            extras.put("accepted", requestFirst);   // by the time a request-first booking is paid, the vendor has accepted
            extras.put("unpriced", requestFirst && totalPaise <= 0);   // quote-only request: the vendor sets the price
            extras.put("quoteChanged", node.path("quoteChanged").asBoolean(false));
            extras.put("listedTotal", formatINR(node.path("listedTotalPaise").asLong(0)));
            extras.put("quoteNote", txt(node, "quoteNote", ""));

            // A refundable deposit (appliance rentals) is charged with the advance but isn't part of the
            // price: show the two apart. advanceAmount stays what the customer pays.
            long depositPaise = Math.min(node.path("depositPaise").asLong(0), advancePaise);
            if (depositPaise > 0) {
                extras.put("deposit", formatINR(depositPaise));
                extras.put("rentalAdvance", formatINR(advancePaise - depositPaise));
            }

            // Build shared context
            EmailContext ctx = new EmailContext();
            ctx.setBookingId(bookingId);
            ctx.setBookingRef(bookingRef);
            ctx.setChefName(chefName);
            ctx.setCustomerName(customerName);
            ctx.setServiceDate(eventDate);
            ctx.setEventType(eventType);
            ctx.setEventTime(eventTime);
            ctx.setEventGuestCount(guestCount);
            ctx.setGuestCount(guestCount);
            ctx.setVenueAddress(venueAddress);
            ctx.setCity(city);
            ctx.setTotalAmount(amount);
            ctx.setAdvanceAmount(formatINR(advancePaise));
            ctx.setBalanceAmount(formatINR(balancePaise));
            ctx.setDuration(durationHours + " hours");
            ctx.setServiceCategory(serviceCategory);
            ctx.setCustomerEmail(customerEmail);
            ctx.setCustomerPhone(customerPhone);
            ctx.setExtras(extras);

            // Driver trips: partner closed the trip with the odometer / the automatic refund went through
            if (topic.equals("event.booking.settled")) {
                handleDriverTripSettled(bookingId, customerId, bookingRef, node, ctx);
                return;
            }
            if (topic.equals("event.booking.visit.scheduled")) {
                handleVisitScheduled(bookingId, customerId, vendorName, bookingRef, node);
                return;
            }
            if (topic.equals("event.booking.deposit.kept")) {
                handleDepositKept(bookingId, customerId, vendorName, bookingRef, node);
                return;
            }
            if (topic.equals("event.booking.refunded")) {
                handleRefunded(bookingId, customerId, bookingRef, node, ctx);
                return;
            }

            if (topic.equals("event.booking.cancelled") && "VENDOR_NO_REPLY".equals(txt(node, "cancelCause", ""))) {
                handleNoReply(bookingId, customerId, vendorUserId, vendorName, bookingRef, eventDate);
                return;
            }
            if (storefront && requestFirst && topic.equals("event.booking.created")) {
                handleStorefrontRequested(bookingId, customerId, vendorUserId, vendorName, customerName,
                        bookingRef, eventDate, ctx);
                return;
            }
            if (storefront && topic.equals("event.booking.created")) {
                handleStorefrontPlaced(bookingId, customerId, vendorName, bookingRef, eventDate, ctx);
                return;
            }
            if (storefront && topic.equals("event.booking.quoted")) {
                handleStorefrontQuoteReady(bookingId, customerId, vendorName, bookingRef, eventDate, ctx);
                return;
            }
            if (storefront && topic.equals("event.booking.advance.paid")) {
                handleStorefrontPaid(bookingId, customerId, vendorUserId, vendorName, customerName,
                        bookingRef, eventDate, ctx);
                return;
            }

            switch (topic) {
                case "event.booking.created" -> handleCreated(bookingId, customerId, chefId, chefName, customerName, bookingRef, eventType, eventDate, amount, ctx);
                case "event.booking.quoted" -> handleQuoted(bookingId, customerId, chefId, chefName, customerName, bookingRef, eventType, amount, ctx);
                case "event.booking.confirmed" -> handleConfirmed(bookingId, customerId, chefId, chefName, customerName, bookingRef, eventType, eventDate, amount, ctx);
                case "event.booking.advance.paid" -> {
                    handleAdvancePaid(bookingId, customerId, chefId, chefName, customerName, bookingRef, eventType, eventDate, amount, ctx);
                    // Quick-book driver at BhramanKaro rates: payment receipt SMS (same DLT template as storefront)
                    if ("DRIVER_HIRE".equals(serviceCategory)) {
                        smsService.sendServiceBookingPaid(customerPhoneOrAccount(customerId, ctx), bookingRef,
                                "BhramanKaro Drivers", eventDate, ctx.getAdvanceAmount());
                    }
                }
                case "event.booking.completed" -> handleCompleted(bookingId, customerId, chefId, chefName, customerName, bookingRef, eventType, amount, ctx);
                case "event.booking.cancelled" -> handleCancelled(bookingId, customerId, chefId, chefName, customerName, bookingRef, eventType, ctx);
                default -> log.warn("Unhandled event booking topic: {}", topic);
            }
        } catch (Exception e) {
            log.error("Error handling event booking event on topic {}: {}", topic, e.getMessage());
        }
    }

    // ── Event Created ────────────────────────────────────────────────────

    private void handleCreated(String bookingId, String customerId, String chefId,
                                String chefName, String customerName, String bookingRef,
                                String eventType, String eventDate, String amount, EmailContext ctx) {
        String label = ctx.getServiceLabel();
        String partner = ctx.getServiceProviderNoun();
        String occasion = (eventType != null && !eventType.isBlank()) ? (eventType + " ") : "";
        String title = capitalise(label) + " Inquiry Submitted";
        String body = "Your " + occasion + label + " inquiry " + bookingRef + " for " + eventDate
                + " has been submitted. We'll match you with the right " + partner + ".";

        // In-app needs a real account UUID — account holders only.
        if (customerId != null) {
            inAppNotificationService.create(
                    UUID.fromString(customerId),
                    title,
                    body,
                    "EVENT_BOOKING_CREATED", bookingId, "EVENT_BOOKING");
        }

        // Email — to the account holder, or the guest's captured email (guest leads
        // have no account, so this is their only confirmation channel besides WA).
        sendHtmlEmail(customerId, title + " — " + bookingRef, "event-booking-created", ctx);

        // WhatsApp acknowledgement to the guest's phone (best-effort; no-op until the
        // MSG91 WA template is approved + configured).
        whatsAppService.sendEventBookingReceived(ctx.getCustomerPhone(), customerName, label, bookingRef);

        log.info("Event booking created notifications sent: {} customer={} guestEmail={} guestPhone={}",
                bookingRef, customerId, ctx.getCustomerEmailAddr() != null, ctx.getCustomerPhone() != null);
    }

    private static String capitalise(String s) {
        if (s == null || s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    // ── Storefront: booking placed (before payment) ──────────────────────

    private void handleStorefrontPlaced(String bookingId, String customerId, String vendorName,
                                        String bookingRef, String eventDate, EmailContext ctx) {
        String title = "Booking placed with " + vendorName;
        String body = "Your booking " + bookingRef + " with " + vendorName + " for " + eventDate
                + " is saved. Pay " + advanceToPay(ctx) + " to confirm it.";
        if (customerId != null) {
            inAppNotificationService.create(UUID.fromString(customerId), title, body,
                    "EVENT_BOOKING_CREATED", bookingId, "EVENT_BOOKING");
        }
        sendHtmlEmail(customerId, title + " — " + bookingRef, "storefront-booking-placed", ctx);
        log.info("Storefront booking placed notifications sent: {} customer={}", bookingRef, customerId);
    }

    // ── Storefront (REQUEST_FIRST): request sent → vendor reviews + quotes ──

    private void handleStorefrontRequested(String bookingId, String customerId, String vendorUserId,
                                           String vendorName, String customerName, String bookingRef,
                                           String eventDate, EmailContext ctx) {
        String respondBy = String.valueOf(ctx.getExtras().getOrDefault("respondBy", ""));
        String items = String.valueOf(ctx.getExtras().getOrDefault("itemsSummary", ""));
        String by = respondBy.isBlank() ? "" : " by " + respondBy;

        if (customerId != null) {
            inAppNotificationService.create(UUID.fromString(customerId), "Request sent to " + vendorName,
                    "Your booking request " + bookingRef + " for " + eventDate + " is with " + vendorName
                            + ". They'll confirm the price" + by + ", then you'll get a link to pay the advance. Nothing to pay yet.",
                    "EVENT_BOOKING_CREATED", bookingId, "EVENT_BOOKING");
        }
        sendHtmlEmail(customerId, "Request sent to " + vendorName + " — " + bookingRef, "storefront-booking-placed", ctx);

        if (vendorUserId != null) {
            inAppNotificationService.create(UUID.fromString(vendorUserId), "New booking request " + bookingRef,
                    customerName + " requested " + (items.isBlank() ? "your service" : items) + " for " + eventDate
                            + ". Review the price and accept" + by + ".",
                    "STOREFRONT_BOOKING_REQUEST", bookingId, "EVENT_BOOKING");
            String vendorEmail = emailOf(vendorUserId);
            if (vendorEmail != null) {
                try {
                    emailTemplateService.sendHtmlEmail(vendorEmail, "New booking request " + bookingRef + " — review & accept",
                            "storefront-vendor-booking-request", ctx);
                } catch (Exception e) {
                    log.warn("Vendor request email failed for {}: {}", bookingRef, e.getMessage());
                }
            }
            smsService.sendVendorBookingRequest(phoneOf(vendorUserId), bookingRef, eventDate, items, respondBy);
        } else {
            log.warn("Storefront request {} has no vendorUserId — vendor not notified", bookingRef);
        }
        log.info("Storefront request notifications sent: {} customer={} vendor={}", bookingRef, customerId, vendorUserId);
    }

    // ── Storefront request closed because the vendor never answered (nothing was paid) ──

    private void handleNoReply(String bookingId, String customerId, String vendorUserId, String vendorName,
                               String bookingRef, String eventDate) {
        noReplyMessage(customerId, bookingId, "Request " + bookingRef + " closed",
                vendorName + " didn't confirm your request for " + eventDate + " in time, so we closed it. "
                        + "You haven't been charged. You can book someone else now.",
                "https://bhramankaro.com/services");
        noReplyMessage(vendorUserId, bookingId, "Request " + bookingRef + " was cancelled",
                "You didn't confirm the request for " + eventDate + " in time, so it was cancelled. "
                        + "Reply before the deadline to keep your next customer.",
                "https://bhramankaro.com/vendor/dashboard");
        log.info("No-reply notifications sent: {} customer={} vendor={}", bookingRef, customerId, vendorUserId);
    }

    private void noReplyMessage(String userId, String bookingId, String title, String body, String link) {
        if (userId == null) return;
        inAppNotificationService.create(UUID.fromString(userId), title, body,
                "EVENT_BOOKING_CANCELLED", bookingId, "EVENT_BOOKING");
        String to = emailOf(userId);
        if (to != null) emailGateway.send(to, title, PlainMail.html(body + "\n\n" + link + "\n\nBhramanKaro"));
    }

    // ── Carpentry / interiors: vendor fixed a site visit (before quoting) ──

    private void handleVisitScheduled(String bookingId, String customerId, String vendorName,
                                      String bookingRef, JsonNode node) {
        if (customerId == null) {
            log.info("Site visit for {} scheduled; no customer account to notify", bookingRef);
            return;
        }
        inAppNotificationService.create(UUID.fromString(customerId), visitTitle(vendorName),
                visitBody(vendorName, bookingRef, txt(node, "siteVisitDate", ""), txt(node, "siteVisitTime", ""),
                        txt(node, "siteVisitNote", "")),
                "EVENT_BOOKING_VISIT", bookingId, "EVENT_BOOKING");
        log.info("Site visit notification sent: {} customer={}", bookingRef, customerId);
    }

    static String visitTitle(String vendorName) {
        return vendorName + " will visit to measure";
    }

    static String visitBody(String vendorName, String bookingRef, String date, String time, String note) {
        String when = date.isBlank() ? "soon" : "on " + date + (time.isBlank() ? "" : " at " + time);
        return vendorName + " will visit " + when + " for " + bookingRef
                + ". After measuring, they'll send you the final price. Nothing to pay until you accept it."
                + (note.isBlank() ? "" : " Note: " + note);
    }

    // ── Storefront (REQUEST_FIRST): vendor accepted → customer gets the payment link ──

    private void handleStorefrontQuoteReady(String bookingId, String customerId, String vendorName,
                                            String bookingRef, String eventDate, EmailContext ctx) {
        boolean changed = Boolean.TRUE.equals(ctx.getExtras().get("quoteChanged"));
        if (customerId != null) {
            inAppNotificationService.create(UUID.fromString(customerId), vendorName + " accepted your request",
                    vendorName + " accepted " + bookingRef + " for " + eventDate
                            + (changed ? " at a revised total of " + ctx.getTotalAmount() : "")
                            + ". Pay " + advanceToPay(ctx) + " to confirm.",
                    "EVENT_BOOKING_QUOTED", bookingId, "EVENT_BOOKING");
        }
        sendHtmlEmail(customerId, vendorName + " accepted — pay " + ctx.getAdvanceAmount() + " to confirm " + bookingRef,
                "storefront-quote-ready", ctx);
        String customerPhone = ctx.getCustomerPhone();
        if ((customerPhone == null || customerPhone.isBlank()) && customerId != null) {
            customerPhone = phoneOf(customerId);
        }
        smsService.sendServiceQuoteReady(customerPhone, vendorName, bookingRef, ctx.getAdvanceAmount());
        log.info("Storefront quote-ready notifications sent: {} customer={} changed={}", bookingRef, customerId, changed);
    }

    // ── Storefront: advance paid → customer receipt + vendor "accept it" ─

    private void handleStorefrontPaid(String bookingId, String customerId, String vendorUserId,
                                      String vendorName, String customerName, String bookingRef,
                                      String eventDate, EmailContext ctx) {
        String respondBy = String.valueOf(ctx.getExtras().getOrDefault("respondBy", ""));
        String items = String.valueOf(ctx.getExtras().getOrDefault("itemsSummary", ""));
        // REQUEST_FIRST: the vendor accepted before the customer paid — payment confirms the booking.
        boolean accepted = Boolean.TRUE.equals(ctx.getExtras().get("accepted"));

        // Customer: in-app + receipt email + SMS
        if (customerId != null) {
            inAppNotificationService.create(UUID.fromString(customerId), accepted ? "Booking confirmed" : "Payment Received",
                    advanceReceived(ctx) + " received for " + bookingRef + " with " + vendorName
                            + (accepted ? ". Your booking is confirmed." : ". " + vendorName + " will confirm shortly.")
                            + " Balance due: " + ctx.getBalanceAmount(),
                    "EVENT_BOOKING_ADVANCE_PAID", bookingId, "EVENT_BOOKING");
        }
        sendHtmlEmail(customerId, "Payment Received — " + bookingRef, "event-booking-advance-paid", ctx);
        String customerPhone = ctx.getCustomerPhone();
        if ((customerPhone == null || customerPhone.isBlank()) && customerId != null) {
            customerPhone = phoneOf(customerId);
        }
        smsService.sendServiceBookingPaid(customerPhone, bookingRef, vendorName, eventDate, ctx.getAdvanceAmount());

        // Vendor: in-app + email + SMS — they must accept before respondBy or the job is released
        if (vendorUserId != null) {
            String deadline = accepted || respondBy.isBlank() ? "" : " Accept by " + respondBy + ".";
            inAppNotificationService.create(UUID.fromString(vendorUserId),
                    (accepted ? "Booking confirmed " : "New paid booking ") + bookingRef,
                    customerName + (accepted ? " paid the advance for " : " booked ")
                            + (items.isBlank() ? "your service" : items) + " on " + eventDate
                            + (accepted ? ". The booking is confirmed." : " and paid the advance." + deadline),
                    "STOREFRONT_BOOKING_PAID", bookingId, "EVENT_BOOKING");
            String vendorEmail = emailOf(vendorUserId);
            if (vendorEmail != null) {
                try {
                    emailTemplateService.sendHtmlEmail(vendorEmail,
                            accepted ? "Advance received — " + bookingRef + " is confirmed"
                                     : "New paid booking " + bookingRef + " — please accept",
                            "storefront-vendor-new-booking", ctx);
                } catch (Exception e) {
                    log.warn("Vendor email failed for {}: {}", bookingRef, e.getMessage());
                }
            }
            if (accepted) {
                smsService.sendVendorAdvanceReceived(phoneOf(vendorUserId), bookingRef, eventDate,
                        String.valueOf(ctx.getExtras().getOrDefault("rentalAdvance", ctx.getAdvanceAmount())));
            } else {
                smsService.sendVendorNewBooking(phoneOf(vendorUserId), bookingRef, eventDate, items, respondBy);
            }
        } else {
            log.warn("Storefront booking {} paid but event has no vendorUserId — vendor not notified", bookingRef);
        }
        log.info("Storefront booking paid notifications sent: {} customer={} vendor={}", bookingRef, customerId, vendorUserId);
    }

    // ── Driver trips: final bill + refund ────────────────────────────────

    private void handleDriverTripSettled(String bookingId, String customerId, String bookingRef,
                                         JsonNode node, EmailContext ctx) {
        String km = String.valueOf(node.path("settledKm").asLong(0));
        String total = ctx.getTotalAmount();
        long refundDue = node.path("refundDuePaise").asLong(0);
        String balance = ctx.getBalanceAmount();
        if (customerId != null) {
            inAppNotificationService.create(UUID.fromString(customerId), "Trip closed: final bill " + total,
                    "Trip " + bookingRef + " is closed: " + km + " km driven, final bill " + total + ". "
                            + (refundDue > 0 ? "You paid more than the final bill; " + formatINR(refundDue) + " is being refunded to your original payment method."
                                             : "Balance due: " + balance + "."),
                    "EVENT_BOOKING_SETTLED", bookingId, "EVENT_BOOKING");
        }
        smsService.sendDriverTripBill(customerPhoneOrAccount(customerId, ctx), bookingRef, km, total,
                refundDue > 0 ? formatINR(0) : balance);
        log.info("Driver trip settled notifications sent: {} km={} refundDue={}", bookingRef, km, refundDue);
    }

    private void handleRefunded(String bookingId, String customerId, String bookingRef, JsonNode node, EmailContext ctx) {
        long paise = node.path("refundAmountPaise").asLong(0);
        if (paise <= 0) { log.warn("Refund event for {} without an amount — skipped", bookingRef); return; }
        String amount = formatINR(paise);
        if (customerId != null) {
            inAppNotificationService.create(UUID.fromString(customerId), "Refund of " + amount + " sent",
                    "We refunded " + amount + " for " + bookingRef + " to your original payment method. "
                            + "Banks usually show it within 5-7 working days.",
                    "EVENT_BOOKING_REFUNDED", bookingId, "EVENT_BOOKING");
        }
        smsService.sendRefundProcessed(customerPhoneOrAccount(customerId, ctx), bookingRef, amount);
        try {
            UserClient.UserInfo u = customerId == null ? null : userClient.getUser(customerId);
            String email = u == null ? null : u.email();
            if (email == null || email.isBlank()) email = ctx.getCustomerEmailAddr();
            if (email != null && !email.isBlank()) {
                emailGateway.send(email, "Refund of " + amount + " sent — " + bookingRef,
                        "Hi,\n\nWe refunded " + amount + " for booking " + bookingRef + " to your original payment method. "
                                + "Banks usually show it within 5-7 working days.\n\nBhramanKaro Team");
            }
        } catch (Exception e) {
            log.warn("Refund email for {} not sent: {}", bookingRef, e.getMessage());
        }
        log.info("Refund notifications sent: {} amount={}", bookingRef, amount);
    }

    /** Appliance rental: the vendor kept part (or all) of the refundable deposit for damage / missing items. */
    private void handleDepositKept(String bookingId, String customerId, String vendorName, String bookingRef, JsonNode node) {
        long deposit = node.path("depositPaise").asLong(0);
        long kept = node.path("depositKeptPaise").asLong(0);
        if (customerId == null || kept <= 0) return;
        String reason = node.path("depositKeptReason").asText("");
        long back = Math.max(0, deposit - kept);
        String body = vendorName + " kept " + formatINR(kept) + " of your " + formatINR(deposit) + " deposit for "
                + bookingRef + (reason.isBlank() ? "." : ": \"" + reason + "\".")
                + (back > 0 ? " The other " + formatINR(back) + " is being refunded to your original payment method." : "")
                + " If you disagree, reply from your booking page or contact BhramanKaro support.";
        inAppNotificationService.create(UUID.fromString(customerId), "Deposit: " + formatINR(kept) + " kept by the vendor",
                body, "EVENT_BOOKING_DEPOSIT_KEPT", bookingId, "EVENT_BOOKING");
        log.info("Deposit-kept notice sent: {} kept={} of {}", bookingRef, kept, deposit);
    }

    private String customerPhoneOrAccount(String customerId, EmailContext ctx) {
        String p = ctx.getCustomerPhone();
        if ((p == null || p.isBlank()) && customerId != null) p = phoneOf(customerId);
        return p;
    }

    private String phoneOf(String userId) {
        try {
            UserClient.UserInfo u = userClient.getUser(userId);
            return u != null && u.phone() != null && !u.phone().isBlank() ? u.phone() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private String emailOf(String userId) {
        try {
            UserClient.UserInfo u = userClient.getUser(userId);
            return u != null && u.email() != null && !u.email().isBlank() ? u.email() : null;
        } catch (Exception e) {
            return null;
        }
    }

    // ── Event Quoted ─────────────────────────────────────────────────────

    private void handleQuoted(String bookingId, String customerId, String chefId,
                               String chefName, String customerName, String bookingRef,
                               String eventType, String amount, EmailContext ctx) {
        if (customerId != null) {
            inAppNotificationService.create(
                    UUID.fromString(customerId),
                    "Your Quote is Ready!",
                    chefName + " has sent a quote of " + amount + " for your " + eventType + " event " + bookingRef + ". Review and confirm!",
                    "EVENT_BOOKING_QUOTED", bookingId, "EVENT_BOOKING");

            sendHtmlEmail(customerId, "Your Quote is Ready — " + bookingRef,
                    "event-booking-quoted", ctx);
        }

        log.info("Event booking quoted notifications sent: {} customer={}", bookingRef, customerId);
    }

    // ── Event Confirmed ──────────────────────────────────────────────────

    private void handleConfirmed(String bookingId, String customerId, String chefId,
                                  String chefName, String customerName, String bookingRef,
                                  String eventType, String eventDate, String amount, EmailContext ctx) {
        if (customerId != null) {
            inAppNotificationService.create(
                    UUID.fromString(customerId),
                    "Event Confirmed!",
                    "Your " + eventType + " event " + bookingRef + " with " + chefName + " for " + eventDate + " is confirmed! Total: " + amount,
                    "EVENT_BOOKING_CONFIRMED", bookingId, "EVENT_BOOKING");

            sendHtmlEmail(customerId, "Event Confirmed — " + bookingRef,
                    "event-booking-confirmed", ctx);
        }

        if (chefId != null) {
            inAppNotificationService.create(
                    UUID.fromString(chefId),
                    "Event Confirmed",
                    "Event " + bookingRef + " for " + customerName + " on " + eventDate + " is confirmed. Total: " + amount,
                    "EVENT_BOOKING_CONFIRMED", bookingId, "EVENT_BOOKING");

            sendHtmlEmail(chefId, "Event Confirmed — " + bookingRef,
                    "event-booking-confirmed", ctx);
        }

        log.info("Event booking confirmed notifications sent: {}", bookingRef);
    }

    // ── Advance Paid ─────────────────────────────────────────────────────

    private void handleAdvancePaid(String bookingId, String customerId, String chefId,
                                    String chefName, String customerName, String bookingRef,
                                    String eventType, String eventDate, String amount, EmailContext ctx) {
        if (customerId != null) {
            inAppNotificationService.create(
                    UUID.fromString(customerId),
                    "Payment Received",
                    "Advance payment of " + ctx.getAdvanceAmount() + " for event " + bookingRef + " has been received. Balance due: " + ctx.getBalanceAmount(),
                    "EVENT_BOOKING_ADVANCE_PAID", bookingId, "EVENT_BOOKING");

            sendHtmlEmail(customerId, "Payment Received — " + bookingRef,
                    "event-booking-advance-paid", ctx);
        }

        if (chefId != null) {
            inAppNotificationService.create(
                    UUID.fromString(chefId),
                    "Advance Payment Received",
                    "Advance of " + ctx.getAdvanceAmount() + " received for event " + bookingRef + " from " + customerName + ".",
                    "EVENT_BOOKING_ADVANCE_PAID", bookingId, "EVENT_BOOKING");

            sendHtmlEmail(chefId, "Advance Payment Received — " + bookingRef,
                    "event-booking-advance-paid", ctx);
        }

        log.info("Event booking advance paid notifications sent: {}", bookingRef);
    }

    // ── Event Completed ──────────────────────────────────────────────────

    private void handleCompleted(String bookingId, String customerId, String chefId,
                                  String chefName, String customerName, String bookingRef,
                                  String eventType, String amount, EmailContext ctx) {
        ctx.setChefEarnings(amount);

        if (customerId != null) {
            inAppNotificationService.create(
                    UUID.fromString(customerId),
                    "Event Complete!",
                    "Your " + eventType + " event " + bookingRef + " is done. How was the experience? Rate now!",
                    "EVENT_BOOKING_COMPLETED", bookingId, "EVENT_BOOKING");

            sendHtmlEmail(customerId, "How was your event? — " + bookingRef,
                    "event-booking-completed", ctx);
        }

        if (chefId != null) {
            inAppNotificationService.create(
                    UUID.fromString(chefId),
                    "Event Completed",
                    "Event " + bookingRef + " complete. Earnings: " + amount + " added to your balance.",
                    "EVENT_BOOKING_COMPLETED", bookingId, "EVENT_BOOKING");
        }

        log.info("Event booking completed notifications sent: {}", bookingRef);
    }

    // ── Event Cancelled ──────────────────────────────────────────────────

    private void handleCancelled(String bookingId, String customerId, String chefId,
                                  String chefName, String customerName, String bookingRef,
                                  String eventType, EmailContext ctx) {
        if (customerId != null) {
            inAppNotificationService.create(
                    UUID.fromString(customerId),
                    "Event Cancelled",
                    "Your " + eventType + " event " + bookingRef + " has been cancelled.",
                    "EVENT_BOOKING_CANCELLED", bookingId, "EVENT_BOOKING");

            sendHtmlEmail(customerId, "Event Cancelled — " + bookingRef,
                    "event-booking-cancelled", ctx);
        }

        if (chefId != null) {
            inAppNotificationService.create(
                    UUID.fromString(chefId),
                    "Event Cancelled",
                    "Event " + bookingRef + " with " + customerName + " has been cancelled.",
                    "EVENT_BOOKING_CANCELLED", bookingId, "EVENT_BOOKING");

            sendHtmlEmail(chefId, "Event Cancelled — " + bookingRef,
                    "event-booking-cancelled", ctx);
        }

        log.info("Event booking cancelled notifications sent: {}", bookingRef);
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private void sendHtmlEmail(String userId, String subject, String templateName, EmailContext ctx) {
        // Resolve the recipient: the account email when there's a userId, otherwise
        // the email the guest typed on the booking (carried on ctx). Guest leads have
        // no account, so the userClient lookup is skipped entirely.
        String email = null;
        if (userId != null && !userId.isBlank()) {
            try {
                UserClient.UserInfo user = userClient.getUser(userId);
                if (user != null) email = user.email();
            } catch (Exception e) {
                log.warn("User lookup failed for {}: {}", userId, e.getMessage());
            }
        }
        if ((email == null || email.isBlank())
                && ctx.getCustomerEmailAddr() != null && !ctx.getCustomerEmailAddr().isBlank()) {
            email = ctx.getCustomerEmailAddr();
        }
        if (email == null || email.isBlank()) {
            log.info("No email for booking {} (template {}) — skipping email", ctx.getBookingRef(), templateName);
            return;
        }
        try {
            emailTemplateService.sendHtmlEmail(email, subject, templateName, ctx);
        } catch (Exception e) {
            log.warn("HTML email failed for template {} to {}: {}", templateName, email, e.getMessage());
            try {
                emailGateway.send(email, subject,
                        capitalise(ctx.getServiceLabel()) + " " + ctx.getBookingRef() + " — " + subject
                        + "\n\nDate: " + ctx.getServiceDate()
                        + "\nAmount: " + ctx.getTotalAmount()
                        + "\n\nView details: https://bhramankaro.com/cooks/my-bookings"
                        + "\n\n" + ctx.getEventBrandTeam());
            } catch (Exception e2) {
                log.error("Plain text email also failed for {}: {}", email, e2.getMessage());
            }
        }
    }

    private String txt(JsonNode node, String field, String defaultVal) {
        return node.has(field) && !node.get(field).isNull() ? node.get(field).asText() : defaultVal;
    }

    /** "the ₹500 advance", or "₹565.50 (₹265.50 advance + ₹300 refundable deposit)". */
    private static String advanceToPay(EmailContext ctx) {
        return ctx.getExtras().containsKey("deposit") ? withDeposit(ctx) : "the " + ctx.getAdvanceAmount() + " advance";
    }

    private static String advanceReceived(EmailContext ctx) {
        return ctx.getExtras().containsKey("deposit") ? withDeposit(ctx) : "Advance of " + ctx.getAdvanceAmount();
    }

    private static String withDeposit(EmailContext ctx) {
        return ctx.getAdvanceAmount() + " (" + ctx.getExtras().get("rentalAdvance") + " advance + "
                + ctx.getExtras().get("deposit") + " refundable deposit)";
    }

    /** With paise when there are any (₹265.50), so the lines of an email add up. */
    private String formatINR(long paise) {
        return "\u20B9" + (paise % 100 == 0 ? String.format("%,d", paise / 100) : String.format("%,.2f", paise / 100.0));
    }
}
