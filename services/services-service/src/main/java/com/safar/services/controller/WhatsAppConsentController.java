package com.safar.services.controller;

import com.safar.services.service.WhatsAppConsentService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * WhatsApp opt-in form (bhramankaro.com/whatsapp).
 *   POST /api/v1/services/whatsapp/opt-in   public
 *   POST /api/v1/services/whatsapp/opt-out  public; same answer whether or not we knew the number
 *   GET  /api/v1/services/admin/whatsapp-consents  admin
 */
@RestController
@RequestMapping("/api/v1/services")
@RequiredArgsConstructor
public class WhatsAppConsentController {

    private final WhatsAppConsentService consents;

    public record OptOut(String phone, String source) {}

    @PostMapping("/whatsapp/opt-in")
    public Map<String, Boolean> optIn(@RequestBody WhatsAppConsentService.OptIn req) {
        consents.optIn(req);
        return Map.of("ok", true);
    }

    @PostMapping("/whatsapp/opt-out")
    public Map<String, Boolean> optOut(@RequestBody OptOut req) {
        consents.optOut(req.phone(), req.source());
        return Map.of("ok", true);
    }

    @GetMapping("/admin/whatsapp-consents")
    public List<WhatsAppConsentService.Consent> list(Authentication auth) {
        boolean isAdmin = auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!isAdmin) throw new AccessDeniedException("Admin access required");
        return consents.current();
    }
}
