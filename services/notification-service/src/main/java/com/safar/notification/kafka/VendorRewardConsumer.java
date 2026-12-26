package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.service.EmailGateway;
import com.safar.notification.service.InAppNotificationService;
import com.safar.notification.service.PlainMail;
import com.safar.notification.service.UserClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Tells a vendor that their first-booking reward is in the wallet. */
@Slf4j
@Component
@RequiredArgsConstructor
public class VendorRewardConsumer {

    private final InAppNotificationService inApp;
    private final UserClient users;
    private final EmailGateway email;
    private final ObjectMapper json;

    @KafkaListener(topics = "vendor.reward.available", groupId = "notification-vendor-reward-group")
    public void onAvailable(String message) {
        try {
            JsonNode n = json.readTree(message);
            String vendor = n.path("vendorUserId").asText();
            String amount = "₹" + n.path("amountPaise").asLong() / 100;
            String title = amount + " added to your BhramanKaro wallet";
            String text = "Well done on your first booking (" + n.path("bookingRef").asText() + "). Your " + amount
                    + " reward is in your wallet. We will pay it with your next payout.";
            inApp.create(UUID.fromString(vendor), title, text, "VENDOR_REWARD", n.path("id").asText(), "VENDOR_WALLET");
            UserClient.UserInfo user = users.getUser(vendor);
            if (user == null || user.email() == null || user.email().isBlank()) return;
            email.send(user.email(), title, PlainMail.html(text
                    + "\n\nSee your wallet: https://bhramankaro.com/vendor/dashboard\n\nTeam BhramanKaro"));
        } catch (Exception e) {
            log.error("Vendor reward message failed: {}", e.getMessage());
        }
    }
}
