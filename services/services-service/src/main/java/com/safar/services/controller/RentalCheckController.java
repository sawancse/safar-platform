package com.safar.services.controller;

import com.safar.services.privacy.ContactAccess;
import com.safar.services.service.RentalCheckService;
import com.safar.services.service.RentalCheckService.RentalView;
import com.safar.services.service.RentalCheckService.Row;
import com.safar.services.service.RentalCheckService.Side;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

/** Rented appliances: photos, return and damage claims, for people with a login (see RentalCheckService). */
@RestController
@RequestMapping("/api/v1/chef-events")
@RequiredArgsConstructor
public class RentalCheckController {

    private final RentalCheckService rentals;
    private final ContactAccess access;

    public record Answer(Boolean agree, String note) {}
    public record Decision(Long keepPaise, String note) {}

    @GetMapping("/{id}/rental")
    public ResponseEntity<RentalView> get(@PathVariable UUID id, Authentication auth) {
        return ok(rentals.view(id, side(id, auth)));
    }

    @PostMapping("/{id}/rental/photos")
    public ResponseEntity<RentalView> addPhoto(@PathVariable UUID id, @RequestParam String stage, @RequestParam String itemKey,
                                               @RequestPart("file") MultipartFile file, Authentication auth) throws IOException {
        return ok(rentals.addPhoto(id, side(id, auth), stage, itemKey, file.getBytes()));
    }

    @PostMapping("/{id}/rental/photos/{photoId}/remove")
    public ResponseEntity<RentalView> removePhoto(@PathVariable UUID id, @PathVariable UUID photoId, Authentication auth) {
        return ok(rentals.removePhoto(id, side(id, auth), photoId));
    }

    @PostMapping("/{id}/rental/delivery")
    public ResponseEntity<RentalView> delivery(@PathVariable UUID id, @RequestBody RentalCheckService.Delivery req, Authentication auth) {
        only(Side.VENDOR, id, auth);
        return ok(rentals.saveDelivery(id, req));
    }

    @PostMapping("/{id}/rental/return")
    public ResponseEntity<RentalView> returned(@PathVariable UUID id, @RequestBody RentalCheckService.Return req, Authentication auth) {
        only(Side.VENDOR, id, auth);
        return ok(rentals.returned(id, req));
    }

    @PostMapping("/{id}/rental/answer")
    public ResponseEntity<RentalView> answer(@PathVariable UUID id, @RequestBody Answer req, Authentication auth) {
        only(Side.CUSTOMER, id, auth);
        if (req.agree() == null) throw new IllegalArgumentException("Choose agree or disagree");
        return ok(rentals.answer(id, req.agree(), req.note()));
    }

    @GetMapping("/admin/damage-claims")
    public ResponseEntity<List<Row>> claims(Authentication auth) {
        admin(auth);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(rentals.claims());
    }

    @PostMapping("/admin/{id}/damage-decision")
    public ResponseEntity<RentalView> decide(@PathVariable UUID id, @RequestBody Decision req, Authentication auth) {
        admin(auth);
        return ok(rentals.decide(UUID.fromString(auth.getName()), id, req.keepPaise(), req.note()));
    }

    /** Someone else's booking is "not found". */
    private Side side(UUID id, Authentication auth) {
        return switch (access.roleOn(access.event(id), auth)) {
            case ADMIN -> Side.ADMIN;
            case CUSTOMER -> Side.CUSTOMER;
            case PARTNER -> Side.VENDOR;
        };
    }

    private void only(Side side, UUID id, Authentication auth) {
        if (side(id, auth) != side) throw new AccessDeniedException("Only the " + side.name().toLowerCase() + " can do this");
    }

    private static void admin(Authentication auth) {
        if (auth == null || auth.getAuthorities().stream().noneMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))) {
            throw new AccessDeniedException("Admin access required");
        }
    }

    private static ResponseEntity<RentalView> ok(RentalView v) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(v);
    }
}
