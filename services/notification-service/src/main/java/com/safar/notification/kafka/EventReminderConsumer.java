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

    record Text(String title, String body) {}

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
        if ("REPLY_2".equals(n.path("kind").asText())) alertTeam(n);
    }

    /** Last chance before the request closes: the team can still phone the vendor. */
    private void alertTeam(JsonNode n) {
        try {
            String ref = n.path("bookingRef").asText();
            String vendor = n.path("partnerName").asText("The vendor");
            email.send(team, "Call " + vendor + ": request " + ref + " not confirmed", PlainMail.html(
                    vendor + " has not confirmed request " + ref + " for " + n.path("date").asText() + at(n) + ".\n\n"
                    + "It will be cancelled automatically at " + n.path("deadline").asText() + ".\n\n"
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
            case "ADVANCE_1", "ADVANCE_2" -> new Text("Pay the advance to confirm " + ref, "Your booking " + ref + " with "
                    + vendor + " is waiting. Pay " + inr(n, "advancePaise") + " to confirm"
                    + (date.isEmpty() ? "." : " " + date + "."));
            case "VISIT" -> new Text("Site visit tomorrow", vendor + " is visiting tomorrow" + at(n) + " for " + ref + ".");
            case "TOMORROW" -> new Text("Your booking is tomorrow", vendor + " is coming tomorrow" + at(n) + " for " + ref
                    + ". Need to talk? Open your booking page.");
            case "TODAY" -> new Text("Your booking is today", "Today" + at(n) + ": " + vendor + ", booking " + ref + ".");
            case "BALANCE_1", "BALANCE_2" -> new Text("Balance due for " + ref, "Balance of " + inr(n, "balancePaise")
                    + " for " + ref + " is due. Pay from your booking page.");
            default -> null;
        };
    }

    /** null = this reminder isn't for the vendor or cook. */
    static Text partnerText(JsonNode n) {
        String ref = n.path("bookingRef").asText();
        String date = n.path("date").asText("");
        String locality = n.path("locality").asText("");
        return switch (n.path("kind").asText()) {
            case "REPLY_1", "REPLY_2" -> new Text(("REPLY_2".equals(n.path("kind").asText()) ? "Last reminder: confirm " : "Please confirm ")
                    + ref, "A customer is waiting for you to confirm request " + ref + (date.isEmpty() ? "" : " for " + date + at(n))
                    + ". Reply by " + n.path("deadline").asText() + ", or it will be cancelled automatically.");
            case "VISIT" -> new Text("Site visit tomorrow", "Your site visit for " + ref + " is tomorrow" + at(n)
                    + ". Open the booking for the address.");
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
                email.send(u.email(), text.title(), PlainMail.html(text.body() + "\n\n" + link + "\n\nBhramanKaro"));
            }
        } catch (Exception e) {
            log.warn("Email reminder failed for booking {}: {}", bookingId, e.getMessage());
        }
    }

    private static String at(JsonNode n) {
        String t = n.path("time").asText("");
        return t.isBlank() ? "" : " at " + t;
    }

    private static String inr(JsonNode n, String field) {
        return "\u20B9" + String.format("%,d", n.path(field).asLong(0) / 100);
    }
}
