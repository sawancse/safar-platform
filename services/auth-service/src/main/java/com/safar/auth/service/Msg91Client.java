package com.safar.auth.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

/**
 * MSG91 OTP API client.
 * Docs: https://docs.msg91.com/reference/send-otp
 */
@Slf4j
@Component
public class Msg91Client {

    @Value("${msg91.auth-key:}")
    private String authKey;

    @Value("${msg91.template-id:}")
    private String templateId;

    @Value("${msg91.sender-id:SAFAR}")
    private String senderId;

    @Value("${msg91.otp-length:6}")
    private int otpLength;

    @Value("${msg91.otp-expiry:10}")
    private int otpExpiry;

    @Value("${msg91.base-url:https://control.msg91.com/api/v5}")
    private String baseUrl;

    private final RestTemplate restTemplate = new RestTemplate();

    /**
     * Send our OTP via MSG91's Flow API using the DLT template.
     * We store the OTP in Redis ourselves for verification.
     *
     * @param phone Phone number (10 digits or with 91 prefix)
     * @param otp   Our generated OTP — passed via the `otp` param so MSG91 sends this exact code
     */
    public boolean sendOtp(String phone, String otp) {
        if (authKey == null || authKey.isBlank()) {
            log.warn("MSG91 auth key not configured, skipping SMS");
            return false;
        }

        try {
            String mobile = normalizePhone(phone);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("authkey", authKey);

            if (templateId == null || templateId.isBlank()) {
                log.warn("MSG91 template id not configured, skipping SMS");
                return false;
            }

            // Send through MSG91's Flow (transactional SMS) API rather than /otp:
            // on our DLT setup /otp sends were accepted but never delivered, while
            // Flow sends with the same template are delivered. The template text
            // uses ##OTP##, filled from the recipient's "OTP" variable.
            Map<String, Object> recipient = new java.util.HashMap<>();
            recipient.put("mobiles", mobile);
            recipient.put("OTP", otp);
            recipient.put("otp", otp);

            Map<String, Object> body = new java.util.HashMap<>();
            body.put("template_id", templateId);
            body.put("short_url", "0");
            body.put("recipients", java.util.List.of(recipient));

            HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(
                    baseUrl + "/flow", request, String.class);

            // MSG91 can answer HTTP 200 with {"type":"error",...}; treat that as a failure.
            String respBody = response.getBody() == null ? "" : response.getBody();
            boolean ok = response.getStatusCode().is2xxSuccessful()
                    && !respBody.replace(" ", "").contains("\"type\":\"error\"");
            if (ok) {
                log.info("MSG91 OTP sent to {} ({})", maskPhone(phone), respBody);
                return true;
            } else {
                log.error("MSG91 OTP failed for {}: {} {}", maskPhone(phone),
                        response.getStatusCode(), response.getBody());
                return false;
            }
        } catch (Exception e) {
            log.error("MSG91 OTP send failed for {}: {}", maskPhone(phone), e.getMessage());
            return false;
        }
    }

    /**
     * Retry/resend OTP via MSG91 retry API.
     */
    public boolean retryOtp(String phone, String retryType) {
        try {
            String mobile = normalizePhone(phone);
            String url = baseUrl + "/otp/retry?mobile=" + mobile + "&retrytype=" + retryType;

            HttpHeaders headers = new HttpHeaders();
            headers.set("authkey", authKey);

            HttpEntity<Void> request = new HttpEntity<>(headers);
            ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);
            return response.getStatusCode().is2xxSuccessful();
        } catch (Exception e) {
            log.error("MSG91 retry failed for {}: {}", maskPhone(phone), e.getMessage());
            return false;
        }
    }

    private String normalizePhone(String phone) {
        String digits = phone.replaceAll("[^0-9]", "");
        // Ensure 91 country code prefix
        if (digits.length() == 10) {
            return "91" + digits;
        }
        return digits;
    }

    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 6) return "***";
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 3);
    }
}
