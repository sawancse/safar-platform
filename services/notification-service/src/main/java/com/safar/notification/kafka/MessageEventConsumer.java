package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.repository.NotificationRepository;
import com.safar.notification.service.InAppNotificationService;
import com.safar.notification.service.PushNotificationService;
import com.safar.notification.service.UserClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

/**
 * Chat message → in-app notification (bell on web / app) + phone push for the recipient.
 *
 * One unread notification per conversation: a new message replaces the older unread one,
 * so a busy chat shows as a single "3 new messages from X" entry instead of flooding the bell.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class MessageEventConsumer {

    static final String TYPE = "NEW_MESSAGE";
    static final String REF_TYPE = "CONVERSATION";

    private final InAppNotificationService inAppNotificationService;
    private final NotificationRepository notificationRepository;
    private final PushNotificationService pushNotificationService;
    private final UserClient userClient;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "message.created", groupId = "notification-message-group")
    @Transactional
    public void onMessageCreated(String message) {
        try {
            JsonNode node = objectMapper.readTree(message);
            String recipient = node.path("recipientId").asText("");
            String sender = node.path("senderId").asText("");
            String conversationId = node.path("conversationId").asText("");
            if (recipient.isBlank() || conversationId.isBlank() || recipient.equals(sender)) return;
            UUID recipientId = UUID.fromString(recipient);

            String senderName = "Someone";
            if (!sender.isBlank()) {
                try {
                    UserClient.UserInfo u = userClient.getUser(sender);
                    if (u != null && u.name() != null && !u.name().isBlank()) senderName = u.name().trim();
                } catch (Exception ignored) { /* keep the generic name */ }
            }
            String preview = node.path("contentPreview").asText("").trim();
            if (preview.isBlank()) preview = "Sent you a message";

            long pending = notificationRepository.countByUserIdAndTypeAndReferenceIdAndReadFalse(
                    recipientId, TYPE, conversationId);
            notificationRepository.deleteUnread(recipientId, TYPE, conversationId);
            long total = pending + 1;
            String title = total > 1
                    ? total + " new messages from " + senderName
                    : "New message from " + senderName;

            inAppNotificationService.create(recipientId, title, preview, TYPE, conversationId, REF_TYPE);
            pushNotificationService.sendToUser(recipientId, title, preview, Map.of(
                    "type", "message",
                    "conversationId", conversationId,
                    "url", "/messages?conversation=" + conversationId));
            log.info("Message notification for {} (conversation {}, {} unread)", recipientId, conversationId, total);
        } catch (Exception e) {
            log.error("Error handling message.created: {}", e.getMessage());
        }
    }
}
