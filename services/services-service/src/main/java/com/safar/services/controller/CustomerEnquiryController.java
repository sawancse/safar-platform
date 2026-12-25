package com.safar.services.controller;

import com.safar.services.service.CustomerEnquiryService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * "Tell us what you need" form.
 *   POST /api/v1/services/enquiries              public
 *   GET  /api/v1/services/admin/enquiries        admin
 *   POST /api/v1/services/admin/enquiries/{id}   admin: status and note
 */
@RestController
@RequestMapping("/api/v1/services")
@RequiredArgsConstructor
public class CustomerEnquiryController {

    private final CustomerEnquiryService enquiries;

    public record Update(String status, String note) {}

    @PostMapping("/enquiries")
    public Map<String, Boolean> create(@RequestBody CustomerEnquiryService.Request req) {
        enquiries.create(req);
        return Map.of("ok", true);
    }

    @GetMapping("/admin/enquiries")
    public List<CustomerEnquiryService.Enquiry> list(Authentication auth) {
        requireAdmin(auth);
        return enquiries.latest();
    }

    @PostMapping("/admin/enquiries/{id}")
    public Map<String, Boolean> update(@PathVariable long id, @RequestBody Update req, Authentication auth) {
        requireAdmin(auth);
        enquiries.update(id, req.status(), req.note());
        return Map.of("ok", true);
    }

    private static void requireAdmin(Authentication auth) {
        boolean isAdmin = auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!isAdmin) throw new AccessDeniedException("Admin access required");
    }
}
