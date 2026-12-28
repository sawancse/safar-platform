package com.safar.services.controller;

import com.safar.services.service.VendorJobLinkService;
import com.safar.services.service.VendorJobLinkService.JobLinkException;
import com.safar.services.service.VendorJobLinkService.JobView;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** The vendor's private job page. No login: the token in the link is the key (see VendorJobLinkService). */
@RestController
@RequestMapping("/api/v1/services/jobs/{token}")
@RequiredArgsConstructor
public class VendorJobLinkController {

    private final VendorJobLinkService jobs;

    public record LocationRequest(double lat, double lng) {}
    public record StartRequest(String code) {}

    @GetMapping
    public ResponseEntity<JobView> get(@PathVariable String token) {
        return ok(jobs.view(token));
    }

    @PostMapping("/location")
    public ResponseEntity<JobView> location(@PathVariable String token, @RequestBody LocationRequest req) {
        return ok(jobs.updateLocation(token, req.lat(), req.lng()));
    }

    @PostMapping("/start")
    public ResponseEntity<JobView> start(@PathVariable String token, @RequestBody StartRequest req) {
        return ok(jobs.start(token, req.code()));
    }

    private static ResponseEntity<JobView> ok(JobView v) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(v);
    }

    @ExceptionHandler(JobLinkException.class)
    public ResponseEntity<Map<String, String>> refused(JobLinkException e) {
        return ResponseEntity.status(e.status()).body(Map.of("message", e.getMessage()));
    }
}
