package com.safar.payment.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.payment.service.RefundService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Refunds a cancelled stay.
 *   in:  booking.refund.requested {bookingId, bookingRef, percent, totalPaise, depositPaise, cancelledAt}
 *   out: booking.refund.result    {bookingId, status PROCESSED|NOTHING_DUE|FAILED, amountPaise, error}
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class StayRefundConsumer {

    private final RefundService refundService;
    private final ObjectMapper objectMapper;
    private final KafkaTemplate<String, String> kafka;

    @KafkaListener(topics = "booking.refund.requested", groupId = "payment-stay-refund-group")
    public void onRefundRequested(String message) {
        String bookingId = null;
        RefundService.StayRefund result;
        try {
            JsonNode n = objectMapper.readTree(message);
            bookingId = n.path("bookingId").asText(null);
            if (bookingId == null || !n.path("percent").isInt()) { log.warn("Stay refund skipped: incomplete request"); return; }
            result = refundService.refundStay(UUID.fromString(bookingId), n.path("percent").asInt(),
                    n.path("totalPaise").asLong(0), n.path("depositPaise").asLong(0),
                    n.hasNonNull("cancelledAt") ? java.time.OffsetDateTime.parse(n.get("cancelledAt").asText()) : null,
                    "Stay cancelled " + n.path("bookingRef").asText(""));
        } catch (Exception e) {
            log.error("Stay refund request failed: {}", e.getMessage(), e);
            if (bookingId == null) return;
            result = new RefundService.StayRefund("FAILED", 0, e.getMessage());
        }
        try {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("bookingId", bookingId);
            m.put("status", result.status());
            m.put("amountPaise", result.amountPaise());
            if (result.error() != null) m.put("error", result.error());
            kafka.send("booking.refund.result", bookingId, objectMapper.writeValueAsString(m));
        } catch (Exception e) {
            log.error("Could not publish stay refund result for {}: {}", bookingId, e.getMessage());
        }
    }
}
