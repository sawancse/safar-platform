package com.safar.services.controller;

import com.safar.services.service.JobCompletion;
import com.safar.services.service.RentalCheckService;
import com.safar.services.service.RentalCheckService.RentalView;
import com.safar.services.service.RentalCheckService.Side;
import com.safar.services.service.VendorJobLinkService;
import com.safar.services.service.VendorJobLinkService.JobLinkException;
import com.safar.services.service.VendorJobLinkService.JobView;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

/** The vendor's private job page. No login: the token in the link is the key (see VendorJobLinkService). */
@RestController
@RequestMapping("/api/v1/services/jobs/{token}")
@RequiredArgsConstructor
public class VendorJobLinkController {

    private final VendorJobLinkService jobs;
    private final RentalCheckService rentals;
    private final JobCompletion completion;

    public record LocationRequest(double lat, double lng) {}
    public record StartRequest(String code) {}
    public record DeclineRequest(String reason) {}

    @GetMapping
    public ResponseEntity<JobView> get(@PathVariable String token) {
        return ok(jobs.view(token));
    }

    @PostMapping("/accept")
    public ResponseEntity<JobView> accept(@PathVariable String token) {
        return ok(jobs.accept(token));
    }

    @PostMapping("/decline")
    public ResponseEntity<Map<String, Boolean>> decline(@PathVariable String token, @RequestBody DeclineRequest req) {
        jobs.decline(token, req.reason());
        return ResponseEntity.ok(Map.of("declined", true));
    }

    @PostMapping("/location")
    public ResponseEntity<JobView> location(@PathVariable String token, @RequestBody LocationRequest req) {
        return ok(jobs.updateLocation(token, req.lat(), req.lng()));
    }

    @PostMapping("/start")
    public ResponseEntity<JobView> start(@PathVariable String token, @RequestBody StartRequest req) {
        return ok(jobs.start(token, req.code()));
    }

    @PostMapping("/finish")
    public ResponseEntity<Map<String, Boolean>> finish(@PathVariable String token) {
        completion.finish(token);
        return ResponseEntity.ok(Map.of("finished", true));
    }

    // ── Rented items: photos and return ───────────────────────

    @GetMapping("/rental")
    public ResponseEntity<RentalView> rental(@PathVariable String token) {
        return rental(rentals.view(jobs.rentalBooking(token), Side.VENDOR));
    }

    @PostMapping("/rental/photos")
    public ResponseEntity<RentalView> addPhoto(@PathVariable String token, @RequestParam String stage, @RequestParam String itemKey,
                                               @RequestPart("file") MultipartFile file) throws IOException {
        return rental(rentals.addPhoto(jobs.rentalBooking(token), Side.VENDOR, stage, itemKey, file.getBytes()));
    }

    @PostMapping("/rental/photos/{photoId}/remove")
    public ResponseEntity<RentalView> removePhoto(@PathVariable String token, @PathVariable UUID photoId) {
        return rental(rentals.removePhoto(jobs.rentalBooking(token), Side.VENDOR, photoId));
    }

    @PostMapping("/rental/delivery")
    public ResponseEntity<RentalView> delivery(@PathVariable String token, @RequestBody RentalCheckService.Delivery req) {
        return rental(rentals.saveDelivery(jobs.rentalBooking(token), req));
    }

    @PostMapping("/rental/return")
    public ResponseEntity<RentalView> returned(@PathVariable String token, @RequestBody RentalCheckService.Return req) {
        return rental(rentals.returned(jobs.rentalBooking(token), req));
    }

    private static ResponseEntity<RentalView> rental(RentalView v) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(v);
    }

    private static ResponseEntity<JobView> ok(JobView v) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(v);
    }

    @ExceptionHandler(JobLinkException.class)
    public ResponseEntity<Map<String, String>> refused(JobLinkException e) {
        return ResponseEntity.status(e.status()).body(Map.of("message", e.getMessage()));
    }
}
