package com.safar.booking.controller;

import com.safar.booking.entity.PgTenancy;
import com.safar.booking.service.TenancyAccess;
import com.safar.booking.repository.PgTenancyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Service-to-service only: the gateway blocks every path with an "internal" segment. */
@RestController
@RequestMapping("/api/v1/internal/pg-tenancies")
@RequiredArgsConstructor
public class InternalTenancyController {

    private final PgTenancyRepository tenancyRepository;
    private final TenancyAccess access;

    /** Who the tenancy belongs to and what its monthly rent is, for payment-service's checks. */
    @GetMapping("/{id}/parties")
    public ResponseEntity<Map<String, Object>> parties(@PathVariable UUID id) {
        PgTenancy t = tenancyRepository.findById(id).orElse(null);
        if (t == null) return ResponseEntity.notFound().build();
        Map<String, Object> out = new HashMap<>();
        out.put("tenantId", t.getTenantId());
        out.put("hostId", access.hostOf(t));
        out.put("monthlyRentPaise", t.getMonthlyRentPaise());
        out.put("totalMonthlyPaise", t.getTotalMonthlyPaise());
        return ResponseEntity.ok(out);
    }
}
