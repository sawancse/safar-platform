package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.service.EmailGateway;
import com.safar.notification.service.PlainMail;
import com.safar.notification.service.InAppNotificationService;
import com.safar.notification.service.UserClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Service-booking reminders from services-service: in-app and email. No phone numbers in the text. */
@Component
@Slf4j
public class EventReminderConsumer {

    private static final String SITE = "https://bhramankaro.com";

    private final InAppNotificationService inApp;
    private final EmailGateway email;
    private final UserClient users;
    private final ObjectMapper json;
    private final String team;

    public EventReminderConsumer(InAppNotificationService inApp, EmailGateway email, UserClient users, ObjectMapper json,
                                 @Value("${notification.enquiry-email:contact@bhramankaro.com}") String team) {
        this.inApp = inApp;
        this.email = email;
        this.users = users;
        this.json = json;
        this.team = team;
    }

    /** @param more only in the email, e.g. links */
    record Text(String title, String body, String more) {
        Text(String title, String body) { this(title, body, ""); }
    }

    @KafkaListener(topics = "event.booking.reminder", groupId = "notification-event-reminder-group")
    public void onReminder(String message) {
        JsonNode n;
        try {
            n = json.readTree(message);
        } catch (Exception e) {
            log.error("Unreadable reminder message: {}", e.getMessage());
            return;
        }
        String id = n.path("bookingId").asText();
        send(n.path("customerId").asText(""), customerText(n), id, SITE + "/cooks/my-bookings/" + id);
        send(n.path("partnerId").asText(""), partnerText(n), id, n.path("partnerIsCook").asBoolean(false)
                ? SITE + "/cooks/dashboard" : SITE + "/vendor/bookings/" + id);
        String kind = n.path("kind").asText();
        if ("REPLY_1".equals(kind) || "REPLY_2".equals(kind)) alertTeam(n, "REPLY_2".equals(kind));
        if ("OVERDUE".equals(kind)) alertOverdue(n);
        if ("CASH_CANCELLED".equals(kind)) alertCashCancelled(n);
        if ("VENDOR_DECLINED".equals(kind)) alertDeclined(n);
        if ("DAMAGE_REVIEW".equals(kind) || "DAMAGE_PAY_VENDOR".equals(kind)) alertDamage(n, "DAMAGE_REVIEW".equals(kind));
    }

    /** The vendor pressed "Can't do it" on the job page: the booking has nobody now. */
    private void alertDeclined(JsonNode n) {
        try {
            String ref = n.path("bookingRef").asText(), name = n.path("partnerName").asText();
            String when = (n.path("date").asText("") + " " + n.path("time").asText("")).trim(), city = n.path("city").asText("");
            String phone = n.path("partnerPhone").asText("");
            email.send(team, "Find another vendor: " + name + " can't do booking " + ref, PlainMail.html(
                    name + (n.path("hadAccepted").asBoolean(false) ? " had accepted booking " : " can't do booking ") + ref
                    + (n.path("hadAccepted").asBoolean(false) ? " but can't do it any more." : ".")
                    + "\n\nReason: " + n.path("reason").asText()
                    + (when.isEmpty() ? "" : "\nJob: " + when) + (city.isBlank() ? "" : ", " + city)
                    + (phone.isBlank() ? "" : "\nVendor's phone: " + phone)
                    + "\n\nNobody is assigned now. Choose another vendor in admin, under Service Bookings: https://admin.bhramankaro.com/service-bookings"));
        } catch (Exception e) {
            log.warn("Declined-job alert failed for booking {}: {}", n.path("bookingId").asText(), e.getMessage());
        }
    }

    /** A deposit waits for our decision, or the vendor was paid before the deposit was settled. */
    private void alertDamage(JsonNode n, boolean review) {
        try {
            String ref = n.path("bookingRef").asText();
            email.send(team, review ? "Decide a damage claim: booking " + ref : "Pay the vendor " + inr(n, "claimPaise") + " more: booking " + ref,
                    PlainMail.html(review
                    ? "The vendor asks for " + inr(n, "claimPaise") + " of the " + inr(n, "depositPaise") + " deposit on booking " + ref + ". "
                        + (n.path("disputed").asBoolean(false) ? "The customer disagrees." : "The customer did not answer in time.")
                        + "\n\nCompare the photos and decide in admin, under Damage Claims: https://admin.bhramankaro.com/damage-claims\n\n"
                        + "The deposit stays on hold until you decide."
                    : "Booking " + ref + " was already paid out to the vendor when " + inr(n, "claimPaise")
                        + " of the deposit became theirs. Please send them this amount separately."));
        } catch (Exception e) {
            log.warn("Damage alert failed for booking {}: {}", n.path("bookingId").asText(), e.getMessage());
        }
    }

    /** Cash can't be refunded through Razorpay, so a person must settle it. */
    private void alertCashCancelled(JsonNode n) {
        try {
            String ref = n.path("bookingRef").asText();
            email.send(team, "Cash to settle: booking " + ref + " was cancelled", PlainMail.html(
                    "Booking " + ref + " was cancelled by " + (n.path("byCustomer").asBoolean(false) ? "the customer" : "the partner or our team")
                    + " after " + inr(n, "cashPaise") + " was paid in cash.\n\nNo automatic refund is possible for cash. "
                    + "Decide by the cancellation rules how much goes back, and return it to the customer yourself.\n\n"
                    + "https://admin.bhramankaro.com"));
        } catch (Exception e) {
            log.warn("Cash cancellation alert failed for booking {}: {}", n.path("bookingId").asText(), e.getMessage());
        }
    }

    /** A booking marked as paid is still open after its date: only a person can say if the job was done. */
    private void alertOverdue(JsonNode n) {
        try {
            String ref = n.path("bookingRef").asText();
            long days = n.path("daysOver").asLong(1);
            long balance = n.path("balancePaise").asLong(0);
            email.send(team, "Close or refund: paid booking " + ref + " is past its date", PlainMail.html(
                    "Booking " + ref + " was for " + n.path("date").asText() + " and is still open, " + days
                    + (days == 1 ? " day" : " days") + " after it should have ended.\n\n"
                    + (n.path("onlinePayment").asBoolean(false) ? advance(n, "Advance of ") + " was paid online."
                            : n.path("cashPayment").asBoolean(false) ? advance(n, "Advance of ") + " was paid in cash."
                            : "It is marked as advance paid, but has no online payment ID. Check whether the money was received.")
                    + (balance > 0 ? " Balance of " + inr(n, "balancePaise") + " is not recorded as paid." : "")
                    + "\n\nIf the job was done, mark it completed. If not, cancel it and check the refund. "
                    + "Nothing happens automatically; you get this again every week until it is closed.\n\n"
                    + "https://admin.bhramankaro.com"));
        } catch (Exception e) {
            log.warn("Overdue alert failed for booking {}: {}", n.path("bookingId").asText(), e.getMessage());
        }
    }

    /** The vendor has been silent for two hours, or the time is nearly up: the team can still phone them. */
    private void alertTeam(JsonNode n, boolean last) {
        try {
            String ref = n.path("bookingRef").asText();
            String vendor = n.path("partnerName").asText("The vendor");
            boolean paid = n.path("paid").asBoolean(false);
            String what = paid ? "paid booking" : "request";
            email.send(team, (last ? "Last chance: call " : "Call ") + vendor + ": " + what + " " + ref + " not confirmed", PlainMail.html(
                    vendor + " has not confirmed " + what + " " + ref + " for " + n.path("date").asText() + at(n) + ".\n\n"
                    + (paid ? "The customer has already paid. If the vendor doesn't accept by " + n.path("deadline").asText()
                            + ", you must find another partner.\n\n"
                            : "It will be cancelled automatically at " + n.path("deadline").asText() + ".\n\n")
                    + "The vendor's number is in admin, under Vendors: https://admin.bhramankaro.com"));
        } catch (Exception e) {
            log.warn("Team alert failed for booking {}: {}", n.path("bookingId").asText(), e.getMessage());
        }
    }

    /** null = this reminder isn't for the customer. */
    static Text customerText(JsonNode n) {
        String ref = n.path("bookingRef").asText();
        String vendor = n.path("partnerName").asText("Your vendor");
        String date = n.path("date").asText("");
        return switch (n.path("kind").asText()) {
            case "REPLY_1" -> waiting(n, ref, vendor, date);
            case "ADVANCE_1", "ADVANCE_2" -> new Text("Pay the advance to confirm " + ref, "Your booking " + ref + " with "
                    + vendor + " is waiting. Pay " + advance(n, "") + " to confirm"
                    + (date.isEmpty() ? "." : " " + date + "."));
            case "VISIT" -> new Text("Site visit tomorrow", vendor + " is visiting tomorrow" + at(n) + " for " + ref + ".");
            case "TOMORROW" -> new Text("Your booking is tomorrow", vendor + " is coming tomorrow" + at(n) + " for " + ref
                    + ". Need to talk? Open your booking page.");
            case "TODAY" -> new Text("Your booking is today", "Today" + at(n) + ": " + vendor + ", booking " + ref + ".");
            case "DAMAGE_CLAIM" -> new Text("Please check: damage reported on " + ref, vendor + " reported damage and asks for "
                    + inr(n, "claimPaise") + " of your " + inr(n, "depositPaise") + " deposit for " + ref
                    + ". See the photos on your booking page and answer by " + n.path("deadline").asText()
                    + ". If you disagree, BhramanKaro looks at both sides and decides.");
            case "BALANCE_1", "BALANCE_2" -> new Text("Balance due for " + ref, "Balance of " + inr(n, "balancePaise")
                    + " for " + ref + " is due. Pay from your booking page.");
            default -> null;
        };
    }

    /** Tells the customer nobody has forgotten them, and who else they could ask. */
    private static Text waiting(JsonNode n, String ref, String vendor, String date) {
        String body = vendor + " hasn't confirmed " + ref + (date.isEmpty() ? "" : " for " + date)
                + " yet. We have reminded them and told our team. They can reply until " + n.path("deadline").asText() + ".";
        if (n.path("paid").asBoolean(false)) {
            return new Text("Still waiting for " + vendor, body + " If they can't take it, we will look for another partner for you.");
        }
        StringBuilder names = new StringBuilder();
        StringBuilder links = new StringBuilder();
        for (JsonNode o : n.path("others")) {
            names.append(names.isEmpty() ? "" : ", ").append(o.path("name").asText());
            links.append("\n").append(o.path("name").asText()).append(": ").append(SITE).append("/services/storefront/").append(o.path("slug").asText());
        }
        return names.isEmpty() ? new Text("Still waiting for " + vendor, body)
                : new Text("Still waiting for " + vendor, body + " Don't want to wait? You can also ask " + names
                        + ". Please cancel this request before you book someone else.", "\n\nOther vendors near you:" + links);
    }

    /** null = this reminder isn't for the vendor or cook. */
    static Text partnerText(JsonNode n) {
        String ref = n.path("bookingRef").asText();
        String date = n.path("date").asText("");
        String locality = n.path("locality").asText("");
        return switch (n.path("kind").asText()) {
            case "REPLY_1", "REPLY_2" -> new Text(("REPLY_2".equals(n.path("kind").asText()) ? "Last reminder: confirm " : "Please confirm ")
                    + ref, "A customer is waiting for you to confirm " + (n.path("paid").asBoolean(false) ? "paid booking " : "request ") + ref + (date.isEmpty() ? "" : " for " + date + at(n))
                    + ". Reply by " + n.path("deadline").asText()
                    + (n.path("paid").asBoolean(false) ? ", or we will give the job to another partner."
                            : ", or it will be cancelled automatically."));
            case "VISIT" -> new Text("Site visit tomorrow", "Your site visit for " + ref + " is tomorrow" + at(n)
                    + ". Open the booking for the address.");
            case "DAMAGE_RESULT" -> new Text("Damage claim settled: " + ref, n.path("keptPaise").asLong(0) > 0
                    ? inr(n, "keptPaise") + " of the deposit is added to your payout for " + ref + "."
                    : "The full deposit for " + ref + " went back to the customer. Open the booking for the reason.");
            case "TOMORROW" -> new Text("Job tomorrow", "Job " + ref + " is tomorrow" + at(n)
                    + (locality.isEmpty() ? "" : ", " + locality) + ". Open the booking for the address.");
            case "TODAY" -> new Text("Job today", "Today" + at(n) + ": booking " + ref
                    + (locality.isEmpty() ? "" : ", " + locality) + ".");
            default -> null;
        };
    }

    private void send(String userId, Text text, String bookingId, String link) {
        if (text == null || userId == null || userId.isBlank()) return;
        try {
            inApp.create(UUID.fromString(userId), text.title(), text.body(), "EVENT_REMINDER", bookingId, "EVENT_BOOKING");
        } catch (Exception e) {
            log.warn("In-app reminder failed for booking {}: {}", bookingId, e.getMessage());
        }
        try {
            UserClient.UserInfo u = users.getUser(userId);
            if (u != null && u.email() != null && !u.email().isBlank()) {
                email.send(u.email(), text.title(), PlainMail.html(text.body() + text.more() + "\n\nYour booking: " + link + "\n\nBhramanKaro"));
            }
        } catch (Exception e) {
            log.warn("Email reminder failed for booking {}: {}", bookingId, e.getMessage());
        }
    }

    private static String at(JsonNode n) {
        String t = n.path("time").asText("");
        return t.isBlank() ? "" : " at " + t;
    }

    /** What is charged first; a refundable deposit in it is named apart, as it isn't part of the price. */
    private static String advance(JsonNode n, String label) {
        long all = n.path("advancePaise").asLong(0), deposit = n.path("depositPaise").asLong(0);
        return deposit <= 0 || deposit > all ? label + inr(all)
                : inr(all) + " (" + inr(all - deposit) + " advance + " + inr(deposit) + " refundable deposit)";
    }

    private static String inr(JsonNode n, String field) {
        return inr(n.path(field).asLong(0));
    }

    /** With paise when there are any, like the booking emails. */
    private static String inr(long paise) {
        return "\u20B9" + (paise % 100 == 0 ? String.format("%,d", paise / 100) : String.format("%,.2f", paise / 100.0));
    }
}
