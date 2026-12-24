package com.safar.services.controller;

import com.safar.services.entity.ChefBooking;
import com.safar.services.service.LiveTrackingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/chef-bookings")
@RequiredArgsConstructor
public class LiveTrackingController {

    private final LiveTrackingService trackingService;
    private final com.safar.services.privacy.ContactAccess contact;

    @PostMapping("/{id}/location")
    public ResponseEntity<ChefBooking> updateLocation(Authentication auth,
                                                       @PathVariable UUID id,
                                                       @RequestParam Double lat,
                                                       @RequestParam Double lng,
                                                       @RequestParam(required = false) Integer etaMinutes) {
        UUID chefUserId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(contact.partnerView(trackingService.updateLocation(chefUserId, id, lat, lng, etaMinutes)));
    }

    /**
     * Share live location + send LOCATION message in chef-customer chat.
     */
    @PostMapping("/{id}/share-location")
    public ResponseEntity<ChefBooking> shareLocationInChat(Authentication auth,
                                                            @PathVariable UUID id,
                                                            @RequestParam Double lat,
                                                            @RequestParam Double lng,
                                                            @RequestParam(required = false) Integer etaMinutes) {
        UUID chefUserId = UUID.fromString(auth.getName());
        return ResponseEntity.ok(contact.partnerView(trackingService.shareLocationInChat(chefUserId, id, lat, lng, etaMinutes)));
    }

    @GetMapping("/{id}/tracking")
    public ResponseEntity<Map<String, Object>> getTracking(@PathVariable UUID id, Authentication auth) {
        contact.roleOn(contact.cookBooking(id), auth);
        return ResponseEntity.ok(trackingService.getTrackingInfo(id));
    }
}
