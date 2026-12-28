package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.service.EmailGateway;
import com.safar.notification.service.InAppNotificationService;
import com.safar.notification.service.PlainMail;
import com.safar.notification.service.SmsService;
import com.safar.notification.service.UserClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Tells a vendor that our team gave them a job, with the link to their private job page.
 * Each channel fails on its own: a broken email must not stop the SMS.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VendorAssignedConsumer {

    private final InAppNotificationService inApp;
    private final UserClient users;
    private final EmailGateway email;
    private final SmsService sms;
    private final ObjectMapper json;

    @KafkaListener(topics = "vendor.assigned", groupId = "notification-vendor-assigned-group")
    public void onAssigned(String message) {
        JsonNode n;
        try {
            n = json.readTree(message);
        } catch (Exception e) {
            log.error("Unreadable vendor.assigned event: {}", e.getMessage());
            return;
        }
        String url = n.path("jobUrl").asText("");
        // Events from before the job link, and jobs that were already over, carry no link.
        if (url.isBlank()) return;

        String ref = n.path("bookingRef").asText();
        String date = n.path("event").path("date").asText("");
        String city = n.path("event").path("city").asText("");
        JsonNode vendor = n.path("vendor");
        String userId = vendor.path("userId").asText("");
        String title = "New job " + ref + (date.isBlank() ? "" : " on " + date);

        String to = vendor.path("email").asText("");
        if (!userId.isBlank()) {
            attempt("in-app", ref, () -> inApp.create(UUID.fromString(userId), title,
                    "BhramanKaro gave you a job" + (city.isBlank() ? "" : " in " + city)
                            + ". Open your dashboard for the address and details.",
                    "VENDOR_ASSIGNED", n.path("eventBookingId").asText(), "VENDOR_BOOKING"));
            if (to.isBlank()) to = emailOf(userId, ref);
        }
        String address = to;
        if (!address.isBlank()) {
            attempt("email", ref, () -> email.send(address, title,
                    PlainMail.html(n.path("jobMessage").asText() + "\n\nTeam BhramanKaro")));
        }
        String phone = vendor.path("whatsapp").asText("").isBlank() ? vendor.path("phone").asText("") : vendor.path("whatsapp").asText();
        attempt("sms", ref, () -> sms.sendVendorJobAssigned(phone, ref, date, url.substring(url.lastIndexOf('/') + 1)));
        log.info("Vendor told about job {}: inApp={} email={}", ref, !userId.isBlank(), !address.isBlank());
    }

    private String emailOf(String userId, String ref) {
        try {
            UserClient.UserInfo u = users.getUser(userId);
            return u == null || u.email() == null ? "" : u.email();
        } catch (Exception e) {
            log.warn("No email found for the vendor of {}: {}", ref, e.getMessage());
            return "";
        }
    }

    private static void attempt(String channel, String ref, Runnable send) {
        try {
            send.run();
        } catch (Exception e) {
            log.error("Vendor {} message for {} failed: {}", channel, ref, e.getMessage());
        }
    }
}
