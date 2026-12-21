package com.safar.services.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * payment-service client: confirms a Razorpay checkout for an event booking before we
 * mark the advance / balance paid. payment-service checks with Razorpay that the payment
 * is real, captured, for this booking's order and covers the amount due, and records
 * the Razorpay payment id (refunds need it).
 */
@Component
@Slf4j
public class PaymentClient {

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final String paymentServiceUrl;

    public PaymentClient(RestTemplate restTemplate, ObjectMapper objectMapper,
                         @Value("${services.payment-service.url:http://localhost:8086}") String paymentServiceUrl) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
        this.paymentServiceUrl = paymentServiceUrl;
    }

    /**
     * @throws IllegalArgumentException the payment doesn't check out (show the customer the reason)
     * @throws IllegalStateException    payment-service / Razorpay unreachable (retry later)
     */
    public void confirmEventPayment(UUID bookingId, String razorpayOrderId, String razorpayPaymentId, long minAmountPaise) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("bookingId", bookingId.toString());
        body.put("razorpayOrderId", razorpayOrderId);
        body.put("razorpayPaymentId", razorpayPaymentId);
        body.put("minAmountPaise", minAmountPaise);
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        try {
            restTemplate.postForEntity(paymentServiceUrl + "/api/v1/internal/payments/confirm-event-payment",
                    new HttpEntity<>(body, h), String.class);
        } catch (HttpStatusCodeException e) {
            String reason = errorOf(e.getResponseBodyAsString());
            log.warn("Payment confirm rejected for booking {} order={} payment={}: {} {}",
                    bookingId, razorpayOrderId, razorpayPaymentId, e.getStatusCode(), reason);
            if (e.getStatusCode().value() == 400) {
                throw new IllegalArgumentException("We couldn't verify this payment: " + reason);
            }
            throw new IllegalStateException("We couldn't verify the payment right now. If money was taken, it is safe — try again in a minute or contact support.");
        } catch (Exception e) {
            log.error("Payment confirm failed for booking {}: {}", bookingId, e.getMessage());
            throw new IllegalStateException("We couldn't verify the payment right now. If money was taken, it is safe — try again in a minute or contact support.");
        }
    }

    public record Captured(UUID bookingId, String razorpayOrderId, String razorpayPaymentId, long amountPaise,
                           java.time.OffsetDateTime capturedAt) {}

    /** Captured Razorpay payments recorded by payment-service for these bookings. Empty on any error. */
    public java.util.List<Captured> capturedForBookings(java.util.Collection<UUID> bookingIds) {
        java.util.List<Captured> out = new java.util.ArrayList<>();
        if (bookingIds == null || bookingIds.isEmpty()) return out;
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        try {
            String json = restTemplate.postForObject(paymentServiceUrl + "/api/v1/internal/payments/captured-for-bookings",
                    new HttpEntity<>(Map.of("bookingIds", bookingIds), h), String.class);
            for (JsonNode n : objectMapper.readTree(json == null ? "[]" : json)) {
                java.time.OffsetDateTime at = null;
                try { at = java.time.OffsetDateTime.parse(n.path("capturedAt").asText()); } catch (Exception ignored) { }
                out.add(new Captured(UUID.fromString(n.path("bookingId").asText()), n.path("razorpayOrderId").asText(null),
                        n.path("razorpayPaymentId").asText(null), n.path("amountPaise").asLong(0), at));
            }
        } catch (Exception e) {
            log.warn("Captured-payments lookup failed: {}", e.getMessage());
        }
        return out;
    }

    /**
     * Booking ids with a captured payment recorded by payment-service, or null when payment-service
     * could not be asked (callers that cancel must then do nothing, not assume "unpaid").
     */
    public java.util.Set<UUID> bookingsWithCapturedPayment(java.util.Collection<UUID> bookingIds) {
        java.util.Set<UUID> out = new java.util.HashSet<>();
        if (bookingIds == null || bookingIds.isEmpty()) return out;
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        try {
            String json = restTemplate.postForObject(paymentServiceUrl + "/api/v1/internal/payments/captured-for-bookings",
                    new HttpEntity<>(Map.of("bookingIds", bookingIds), h), String.class);
            for (JsonNode n : objectMapper.readTree(json == null ? "[]" : json)) {
                out.add(UUID.fromString(n.path("bookingId").asText()));
            }
            return out;
        } catch (Exception e) {
            log.warn("Captured-payments lookup failed: {}", e.getMessage());
            return null;
        }
    }

    private String errorOf(String json) {
        try {
            JsonNode n = objectMapper.readTree(json);
            return n.path("error").asText("payment not valid");
        } catch (Exception e) {
            return "payment not valid";
        }
    }
}
