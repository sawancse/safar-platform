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

    private String errorOf(String json) {
        try {
            JsonNode n = objectMapper.readTree(json);
            return n.path("error").asText("payment not valid");
        } catch (Exception e) {
            return "payment not valid";
        }
    }
}
