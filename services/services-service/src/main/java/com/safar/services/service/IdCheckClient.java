package com.safar.services.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Calls user-service's identity checks (/api/v1/internal/id-checks), which hold the
 * provider (test "sandbox" for now), the audit log and the daily attempt limit.
 * Never throws: if user-service can't be reached the result is UNAVAILABLE and the
 * document simply waits for our team.
 */
@Component
@Slf4j
public class IdCheckClient {

    public record Result(String outcome, boolean passed, Boolean nameMatches, String nameOnRecord,
                         String message, String validTill, String provider) {
        public boolean refused() { return "INVALID".equals(outcome); }
        static Result unavailable(String why) {
            return new Result("UNAVAILABLE", false, null, null, why, null, null);
        }
    }

    private final RestTemplate http;
    private final String base;

    public IdCheckClient(@Value("${services.user-service.url}") String userServiceUrl) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(3_000);
        f.setReadTimeout(25_000);
        this.http = new RestTemplate(f);
        this.base = userServiceUrl + "/api/v1/internal/id-checks";
    }

    public Result pan(UUID userId, String pan, String name) {
        Map<String, Object> body = new HashMap<>();
        body.put("userId", userId);
        body.put("pan", pan);
        body.put("name", name);
        return post("/pan", body);
    }

    public Result drivingLicence(UUID userId, String number, LocalDate dob, String name) {
        Map<String, Object> body = new HashMap<>();
        body.put("userId", userId);
        body.put("licenceNumber", number);
        body.put("dateOfBirth", dob == null ? null : dob.toString());
        body.put("name", name);
        return post("/driving-licence", body);
    }

    private Result post(String path, Map<String, Object> body) {
        try {
            JsonNode n = http.postForObject(base + path, body, JsonNode.class);
            if (n == null) return Result.unavailable("No answer from the verification service");
            return new Result(n.path("outcome").asText("UNAVAILABLE"), n.path("passed").asBoolean(false),
                    n.path("nameMatches").isBoolean() ? n.path("nameMatches").asBoolean() : null,
                    text(n, "nameOnRecord"), text(n, "message"), text(n, "validTill"), text(n, "provider"));
        } catch (org.springframework.web.client.HttpClientErrorException.Conflict e) {
            // user-service refuses with 409 when the daily attempt limit is used up
            throw new IllegalStateException("Too many verification attempts today. Please try again tomorrow or contact support.");
        } catch (Exception e) {
            log.warn("ID check {} failed: {}", path, e.toString());
            return Result.unavailable("The verification service is not responding; our team will check this");
        }
    }

    private static String text(JsonNode n, String f) {
        return n.hasNonNull(f) ? n.get(f).asText() : null;
    }
}
