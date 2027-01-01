package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Tells our team by email (notification-service, topic {@code refund.failed}) that a refund failed.
 * Sent for the first failure and for the last one, not for the automatic tries in between.
 */
@Slf4j
final class RefundAlert {

    static final String TOPIC = "refund.failed";
    private static final ObjectMapper JSON = new ObjectMapper();

    private RefundAlert() {}

    /** @param page admin page with the retry button; {@code amountPaise} 0 = not known */
    static void send(KafkaTemplate<String, String> kafka, UUID bookingId, String bookingRef, String what,
                     long amountPaise, int tries, int maxTries, String error, String page) {
        boolean willRetry = tries < maxTries;
        if (willRetry && tries > 1) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bookingId", bookingId.toString());
        m.put("bookingRef", bookingRef);
        m.put("what", what);
        m.put("amountPaise", amountPaise);
        m.put("tries", tries);
        m.put("willRetry", willRetry);
        m.put("error", error);
        m.put("page", page);
        Runnable send = () -> {
            try {
                kafka.send(TOPIC, bookingId.toString(), JSON.writeValueAsString(m));
            } catch (Exception e) {
                log.warn("Refund alert for {} not sent: {}", bookingRef, e.getMessage());
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) { send.run(); return; }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { send.run(); }
        });
    }
}
