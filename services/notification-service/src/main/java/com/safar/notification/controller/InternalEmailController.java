package com.safar.notification.controller;

import com.safar.notification.service.EmailFailureGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** For auth-service only; the gateway blocks /internal. The address is in the body to keep it out of URLs. */
@RestController
@RequestMapping("/api/v1/internal/emails")
@RequiredArgsConstructor
public class InternalEmailController {

    private final EmailFailureGuard guard;

    public record EmailRequest(String email) {}

    @PostMapping("/status")
    public Map<String, Boolean> status(@RequestBody EmailRequest req) {
        return Map.of("notWorking", guard.isNotWorking(req.email()));
    }

    @PostMapping("/confirmed")
    public ResponseEntity<Void> confirmed(@RequestBody EmailRequest req) {
        guard.confirm(req.email());
        return ResponseEntity.noContent().build();
    }
}
