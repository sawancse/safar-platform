package com.safar.listing.controller;

import com.safar.listing.dto.PricingRuleRequest;
import com.safar.listing.dto.PricingRuleResponse;
import com.safar.listing.dto.StayPriceResponse;
import com.safar.listing.service.PricingRuleService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/listings/{listingId}/pricing-rules")
@RequiredArgsConstructor
public class PricingRuleController {

    private final PricingRuleService pricingRuleService;

    @PostMapping
    public ResponseEntity<PricingRuleResponse> createRule(Authentication auth,
                                                           @PathVariable UUID listingId,
                                                           @Valid @RequestBody PricingRuleRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(pricingRuleService.createRule(listingId, UUID.fromString(auth.getName()), req));
    }

    @GetMapping
    public ResponseEntity<List<PricingRuleResponse>> getRules(@PathVariable UUID listingId) {
        return ResponseEntity.ok(pricingRuleService.getRules(listingId));
    }

    @PutMapping("/{ruleId}")
    public ResponseEntity<PricingRuleResponse> updateRule(Authentication auth,
                                                           @PathVariable UUID listingId,
                                                           @PathVariable UUID ruleId,
                                                           @Valid @RequestBody PricingRuleRequest req) {
        return ResponseEntity.ok(pricingRuleService.updateRule(listingId, ruleId, UUID.fromString(auth.getName()), req));
    }

    @DeleteMapping("/{ruleId}")
    public ResponseEntity<Void> deleteRule(Authentication auth,
                                            @PathVariable UUID listingId,
                                            @PathVariable UUID ruleId) {
        pricingRuleService.deleteRule(listingId, ruleId, UUID.fromString(auth.getName()));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/preview")
    public ResponseEntity<Map<String, Object>> previewPrice(
            @PathVariable UUID listingId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) UUID roomTypeId) {
        StayPriceResponse.Price price = pricingRuleService.previewNight(listingId, roomTypeId, date);
        String ruleName = price.nights().get(0).ruleName();

        return ResponseEntity.ok(Map.of(
                "date", date.toString(),
                "basePricePaise", price.basePricePaise(),
                "effectivePricePaise", price.totalPaise(),
                "rulesApplied", ruleName == null ? List.of() : List.of(ruleName),
                "listingId", listingId.toString()
        ));
    }

    /** Public: what each night costs after pricing rules. Used by the website and by booking-service. */
    @GetMapping("/stay-price")
    public ResponseEntity<StayPriceResponse> stayPrice(
            @PathVariable UUID listingId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkIn,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOut) {
        return ResponseEntity.ok(pricingRuleService.stayPrice(listingId, checkIn, checkOut));
    }
}
