package com.safar.services.controller;

import com.safar.services.repository.EventBookingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/** Service-to-service only (the gateway blocks every "internal" path): used by the chat filter. */
@RestController
@RequestMapping("/api/v1/internal/service-contact")
@RequiredArgsConstructor
public class InternalContactController {

    private final EventBookingRepository eventRepo;

    @GetMapping("/open")
    public ResponseEntity<Map<String, Boolean>> open(@RequestParam UUID a, @RequestParam UUID b) {
        return ResponseEntity.ok(Map.of("open",
                eventRepo.contactOpenBetween(a, b, OffsetDateTime.now().minusHours(48))));
    }
}
