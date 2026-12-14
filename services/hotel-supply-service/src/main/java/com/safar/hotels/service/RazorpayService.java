package com.safar.hotels.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Razorpay order creation + checkout-signature verification for hotel bookings.
 * Self-contained (same pattern as insurance-service) so hotel-supply-service owns its
 * own payment confirmation and never trusts client-supplied payment ids.
 */
@Service
@Slf4j
public class RazorpayService {

    private final WebClient razorpayWebClient;
    private final ObjectMapper objectMapper;

    @Value("${razorpay.key-id:}")
    private String keyId;

    @Value("${razorpay.key-secret:}")
    private String keySecret;

    public RazorpayService(@Qualifier("razorpayWebClient") WebClient razorpayWebClient, ObjectMapper objectMapper) {
        this.razorpayWebClient = razorpayWebClient;
        this.objectMapper = objectMapper;
    }

    public boolean isConfigured() {
        return keyId != null && !keyId.isBlank() && keySecret != null && !keySecret.isBlank();
    }

    public String getKeyId() { return keyId; }

    /** Create a Razorpay order (auto-capture); returns the order id (order_XXXX). */
    public String createOrder(long amountPaise, String receipt) {
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("amount", amountPaise);
            body.put("currency", "INR");
            body.put("receipt", receipt);
            body.put("payment_capture", 1);
            String basic = Base64.getEncoder()
                    .encodeToString((keyId + ":" + keySecret).getBytes(StandardCharsets.UTF_8));
            String raw = razorpayWebClient.post()
                    .uri("/v1/orders")
                    .header(HttpHeaders.AUTHORIZATION, "Basic " + basic)
                    .bodyValue(objectMapper.writeValueAsString(body))
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(Duration.ofSeconds(10))
                    .block();
            JsonNode resp = objectMapper.readTree(raw == null ? "{}" : raw);
            String orderId = resp.path("id").asText("");
            if (orderId.isBlank()) throw new IllegalStateException("Razorpay returned no order id");
            return orderId;
        } catch (Exception e) {
            throw new IllegalStateException("Razorpay order creation failed: " + e.getMessage(), e);
        }
    }

    /**
     * Refund (part of) a captured payment. Returns the Razorpay refund id (rfnd_XXXX).
     * Razorpay itself rejects refunds that would exceed the captured amount, so a
     * retried full refund cannot pay out twice.
     */
    public String refund(String paymentId, long amountPaise, String receipt) {
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("amount", amountPaise);
            body.put("speed", "normal");
            body.put("receipt", receipt);
            String basic = Base64.getEncoder()
                    .encodeToString((keyId + ":" + keySecret).getBytes(StandardCharsets.UTF_8));
            String raw = razorpayWebClient.post()
                    .uri("/v1/payments/{id}/refund", paymentId)
                    .header(HttpHeaders.AUTHORIZATION, "Basic " + basic)
                    .bodyValue(objectMapper.writeValueAsString(body))
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(Duration.ofSeconds(15))
                    .block();
            JsonNode resp = objectMapper.readTree(raw == null ? "{}" : raw);
            String refundId = resp.path("id").asText("");
            if (refundId.isBlank()) throw new IllegalStateException("Razorpay returned no refund id");
            return refundId;
        } catch (org.springframework.web.reactive.function.client.WebClientResponseException e) {
            throw new IllegalStateException("Razorpay refund failed: " + e.getStatusCode() + " "
                    + e.getResponseBodyAsString(), e);
        } catch (Exception e) {
            throw new IllegalStateException("Razorpay refund failed: " + e.getMessage(), e);
        }
    }

    /**
     * The captured payment on an order, if any. Used to recover a payment whose
     * confirm-payment call never reached us (tab closed, network drop).
     */
    public java.util.Optional<String> capturedPaymentId(String orderId) {
        try {
            String basic = Base64.getEncoder()
                    .encodeToString((keyId + ":" + keySecret).getBytes(StandardCharsets.UTF_8));
            String raw = razorpayWebClient.get()
                    .uri("/v1/orders/{id}/payments", orderId)
                    .header(HttpHeaders.AUTHORIZATION, "Basic " + basic)
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(Duration.ofSeconds(10))
                    .block();
            for (JsonNode p : objectMapper.readTree(raw == null ? "{}" : raw).path("items")) {
                if ("captured".equals(p.path("status").asText())) return java.util.Optional.of(p.path("id").asText());
            }
            return java.util.Optional.empty();
        } catch (Exception e) {
            throw new IllegalStateException("Razorpay order lookup failed: " + e.getMessage(), e);
        }
    }

    /** Checkout signature: HMAC_SHA256(orderId|paymentId, keySecret) == signature (constant-time). */
    public boolean verifyPaymentSignature(String orderId, String paymentId, String signature) {
        if (!isConfigured() || orderId == null || paymentId == null || signature == null) return false;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(keySecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String expected = HexFormat.of().formatHex(
                    mac.doFinal((orderId + "|" + paymentId).getBytes(StandardCharsets.UTF_8)));
            return MessageDigest.isEqual(
                    expected.getBytes(StandardCharsets.UTF_8),
                    signature.toLowerCase().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            log.error("Razorpay signature check error: {}", e.getMessage());
            return false;
        }
    }
}
