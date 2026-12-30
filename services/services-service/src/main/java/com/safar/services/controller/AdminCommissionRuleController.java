package com.safar.services.controller;

import com.safar.services.service.CommissionRules;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** Commission for one vendor, or a flat rate for everyone between two dates. Admin only. */
@RestController
@RequestMapping("/api/v1/services/admin/commission-rules")
@RequiredArgsConstructor
public class AdminCommissionRuleController {

    private final CommissionRules rules;

    @GetMapping
    public List<CommissionRules.Rule> list(Authentication auth) {
        requireAdmin(auth);
        return rules.list();
    }

    @PostMapping
    public List<CommissionRules.Rule> add(Authentication auth, @RequestBody CommissionRules.NewRule body) {
        rules.add(body, requireAdmin(auth));
        return rules.list();
    }

    @PostMapping("/{id}/end")
    public List<CommissionRules.Rule> end(Authentication auth, @PathVariable UUID id) {
        rules.end(id, requireAdmin(auth));
        return rules.list();
    }

    private static UUID requireAdmin(Authentication auth) {
        if (auth == null || auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN"))) {
            throw new AccessDeniedException("Admin access required");
        }
        return UUID.fromString(auth.getName());
    }
}
