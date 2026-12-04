package com.safar.payment.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.payment.entity.RefundRecord;
import com.safar.payment.entity.enums.RefundStatus;
import com.safar.payment.entity.enums.RefundType;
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
 * Event-booking refunds requested by services-service (today: a driver trip whose
 * final odometer bill came in under the advance paid).
 *
 *   in:  event.booking.refund.requested {bookingId, bookingRef, razorpayPaymentId,
 *        razorpayOrderId, amountPaise, reason, type}
 *   out: event.booking.refund.result    {bookingId, status PROCESSED|FAILED,
 *        refundId, gatewayRefundId, amountPaise, error}
 *
 * The refund is checked against Razorpay and is idempotent per booking, so a
 * redelivered or re-sent request never refunds twice.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class EventRefundConsumer {

    private final RefundService refundService;
    private final ObjectMapper objectMapper;
    private final KafkaTemplate<String, String> kafka;

    @KafkaListener(topics = "event.booking.refund.requested", groupId = "payment-event-refund-group")
    public void onRefundRequested(String message) {
        String bookingId = null;
        try {
            JsonNode n = objectMapper.readTree(message);
            bookingId = n.path("bookingId").asText(null);
            if (bookingId == null) { log.warn("Event refund skipped: no bookingId"); return; }
            RefundType type = "DRIVER_SETTLEMENT".equals(n.path("type").asText()) ? RefundType.DRIVER_SETTLEMENT : null;
            if (type == null) { log.warn("Event refund skipped: unsupported type {}", n.path("type").asText()); return; }

            RefundRecord r = refundService.refundCapturedPayment(
                    UUID.fromString(bookingId),
                    n.path("razorpayPaymentId").asText(null),
                    n.path("razorpayOrderId").asText(null),
                    n.path("amountPaise").asLong(0),
                    n.path("reason").asText("Trip settlement"),
                    type);
            String status = r.getStatus() == RefundStatus.COMPLETED ? "PROCESSED"
                    : r.getStatus() == RefundStatus.FAILED ? "FAILED" : "PENDING";   // an earlier attempt is still in flight
            publish(bookingId, status,
                    r.getId().toString(), r.getGatewayRefundId(), r.getAmountPaise(), r.getFailureReason());
        } catch (Exception e) {
            log.error("Event refund request failed: {}", e.getMessage(), e);
            if (bookingId != null) publish(bookingId, "FAILED", null, null, 0, e.getMessage());
        }
    }

    private void publish(String bookingId, String status, String refundId, String gatewayRefundId, long amount, String error) {
        try {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("bookingId", bookingId);
            m.put("status", status);
            if (refundId != null) m.put("refundId", refundId);
            if (gatewayRefundId != null) m.put("gatewayRefundId", gatewayRefundId);
            m.put("amountPaise", amount);
            if (error != null) m.put("error", error);
            kafka.send("event.booking.refund.result", bookingId, objectMapper.writeValueAsString(m));
        } catch (Exception e) {
            log.error("Could not publish refund result for {}: {}", bookingId, e.getMessage());
        }
    }
}
