package com.safar.services.controller;

import com.safar.services.service.QrScanService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * "Scan to book" QR stands.
 *   POST /api/v1/services/qr/scan  {kind: "s"|"l", key, visitor}  public; called by the web /q/{kind}/{key} redirect
 *   GET  /api/v1/services/qr/me                                     vendor / host: scan counts for their QRs
 */
@RestController
@RequestMapping("/api/v1/services/qr")
@RequiredArgsConstructor
public class QrScanController {

    private final QrScanService qr;

    @PostMapping("/scan")
    public ResponseEntity<QrScanService.Scan> scan(@RequestBody(required = false) Map<String, String> body) {
        if (body == null) return ResponseEntity.ok(new QrScanService.Scan(false));
        return ResponseEntity.ok(qr.record(body.get("kind"), body.get("key"), body.get("visitor")));
    }

    @GetMapping("/me")
    public ResponseEntity<List<QrScanService.TargetStats>> mine(Authentication auth) {
        return ResponseEntity.ok(qr.statsFor(UUID.fromString(auth.getName())));
    }
}
