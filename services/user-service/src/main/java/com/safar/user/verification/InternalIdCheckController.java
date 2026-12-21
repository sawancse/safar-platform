package com.safar.user.verification;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Identity checks for other services (services-service checks drivers' licences and
 * vendors' PAN at upload). Under /api/v1/internal, which the gateway does not route,
 * so it is not reachable from the internet. Same provider, logging and daily limit as host KYC.
 */
@RestController
@RequestMapping("/api/v1/internal/id-checks")
@RequiredArgsConstructor
public class InternalIdCheckController {

    private final IdVerificationService checks;

    public record PanCheckRequest(UUID userId, String pan, String name, LocalDate dateOfBirth) {}
    public record LicenceCheckRequest(UUID userId, String licenceNumber, LocalDate dateOfBirth, String name) {}

    @PostMapping("/pan")
    public Map<String, Object> pan(@RequestBody PanCheckRequest r) {
        return body(checks.pan(r.userId(), r.pan() == null ? null : r.pan().trim().toUpperCase(),
                r.name(), r.dateOfBirth()));
    }

    @PostMapping("/driving-licence")
    public Map<String, Object> licence(@RequestBody LicenceCheckRequest r) {
        return body(checks.drivingLicence(r.userId(), r.licenceNumber(), r.dateOfBirth(), r.name()));
    }

    static Map<String, Object> body(IdVerificationService.Verdict v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("outcome", v.result().outcome().name());
        m.put("passed", v.passed());
        m.put("nameMatches", v.nameMatches());
        m.put("nameOnRecord", v.result().nameOnRecord());
        m.put("message", v.result().message());
        m.put("validTill", v.result().validTill());
        m.put("reference", v.result().reference());
        m.put("provider", v.provider());
        return m;
    }
}
