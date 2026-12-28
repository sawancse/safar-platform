package com.safar.services.controller;

import com.safar.services.service.FixedPriceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Prices of the fixed-price pages (puja, cake, decor, music, staff, appliances) and the commission on them. */
@RestController
@RequiredArgsConstructor
public class FixedPriceController {

    private static final String ADMIN = "/api/v1/services/admin/fixed-prices";

    private final FixedPriceService prices;

    /** Public: what the website and mobile app show. */
    @GetMapping("/api/v1/services/fixed-prices")
    public ResponseEntity<Map<String, Map<String, Long>>> current() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(prices.publicPrices());
    }

    @GetMapping(ADMIN)
    public List<FixedPriceService.Row> list(Authentication auth) {
        admin(auth);
        return prices.rows();
    }

    /** amount: paise; 1/100 percent for COMMISSION, WEEKEND_PCT and MUHURAT_PCT; 1 for a MUHURAT_DATE */
    public record Change(Long amount) {}

    @PutMapping(ADMIN + "/{kind}/{key}")
    public FixedPriceService.Row set(Authentication auth, @PathVariable String kind, @PathVariable String key, @RequestBody Change body) {
        return prices.set(kind, key, body.amount(), admin(auth));
    }

    @DeleteMapping(ADMIN + "/{kind}/{key}")
    public FixedPriceService.Row reset(Authentication auth, @PathVariable String kind, @PathVariable String key) {
        return prices.reset(kind, key, admin(auth));
    }

    private static UUID admin(Authentication auth) {
        if (auth == null || auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN"))) {
            throw new AccessDeniedException("Admin access required");
        }
        return UUID.fromString(auth.getName());
    }
}
