package com.safar.services.controller;

import com.safar.services.service.VendorLeadService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Admin vendor-lead queue: import numbers, search Google Places, invite on WhatsApp.
 * Invites go out from the admin's own WhatsApp (click-to-chat link); nothing is sent automatically.
 */
@RestController
@RequestMapping("/api/v1/services/admin/leads")
@RequiredArgsConstructor
public class AdminVendorLeadController {

    private final VendorLeadService leadService;
    private final com.safar.services.service.VendorCallListService callList;

    private UUID admin(Authentication auth) {
        boolean isAdmin = auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!isAdmin) throw new AccessDeniedException("Admin access required");
        return UUID.fromString(auth.getName());
    }

    public record ImportRequest(String text, String source, String serviceType, String city) {}

    @PostMapping("/import")
    public VendorLeadService.ImportResult importLeads(Authentication auth, @RequestBody ImportRequest req) {
        UUID adminId = admin(auth);
        return leadService.importLeads(req.text(), req.source(), req.serviceType(), req.city(), adminId);
    }

    @GetMapping
    public Map<String, Object> list(Authentication auth) {
        admin(auth);
        List<VendorLeadService.LeadView> leads = leadService.list();
        return Map.of("leads", leads, "invitedToday", leadService.invitedToday());
    }

    @PostMapping("/{id}/invite")
    public VendorLeadService.InviteResult invite(Authentication auth, @PathVariable UUID id) {
        return leadService.invite(id, admin(auth));
    }

    /** Today's calls: due follow-ups, then vendors nobody has contacted yet. */
    @GetMapping("/call-list")
    public com.safar.services.service.VendorCallListService.CallList callList(Authentication auth,
            @RequestParam(required = false) String serviceType, @RequestParam(required = false) String city) {
        admin(auth);
        return callList.today(serviceType, city);
    }

    /** The WhatsApp link for a lead on the call list. Not counted as sent until the admin says so. */
    @PostMapping("/{id}/whatsapp-link")
    public VendorLeadService.InviteResult whatsAppLink(Authentication auth, @PathVariable UUID id) {
        return leadService.prepareInvite(id, admin(auth));
    }

    public record ContactRequest(String outcome, String note, java.time.LocalDate followUpOn) {}

    @PostMapping("/{id}/contacts")
    public com.safar.services.entity.VendorLead contact(Authentication auth, @PathVariable UUID id, @RequestBody ContactRequest req) {
        UUID adminId = admin(auth);
        return callList.record(id, req.outcome(), req.note(), req.followUpOn(), adminId);
    }

    public record StatusRequest(String status, String note) {}

    @PostMapping("/{id}/status")
    public VendorLeadService.LeadView status(Authentication auth, @PathVariable UUID id, @RequestBody StatusRequest req) {
        admin(auth);
        return leadService.setStatus(id, req.status(), req.note());
    }

    @GetMapping("/places")
    public VendorLeadService.PlaceSearch places(Authentication auth, @RequestParam String q,
                                                @RequestParam(required = false) String pageToken) {
        admin(auth);
        return leadService.searchPlaces(q, pageToken);
    }

    public record PlaceInviteRequest(String phone, String businessName, String serviceType, String city) {}

    @PostMapping("/places/invite")
    public VendorLeadService.InviteResult inviteFromPlace(Authentication auth, @RequestBody PlaceInviteRequest req) {
        UUID adminId = admin(auth);
        return leadService.inviteFromPlace(req.phone(), req.businessName(), req.serviceType(), req.city(), adminId);
    }
}
