package com.safar.hotels.controller;

import com.safar.hotels.config.HotelsProperties;
import com.safar.hotels.entity.HotelBooking;
import com.safar.hotels.entity.HotelBookingStatus;
import com.safar.hotels.entity.MarkupRule;
import com.safar.hotels.repository.HotelBookingRepository;
import com.safar.hotels.repository.MarkupRuleRepository;
import com.safar.hotels.service.HotelBookingService;
import com.safar.hotels.service.MarkupService;
import com.safar.hotels.supplier.HotelSupplierRegistry;
import com.safar.hotels.supplier.liteapi.LiteApiHotelAdapter;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.*;

/** Admin-only (SecurityConfig: /api/v1/hotels/admin/** requires ROLE_ADMIN). */
@RestController
@RequestMapping("/api/v1/hotels/admin")
@RequiredArgsConstructor
public class HotelAdminController {

    private final HotelSupplierRegistry registry;
    private final HotelsProperties props;
    private final HotelBookingRepository bookingRepository;
    private final MarkupRuleRepository markupRuleRepository;
    private final MarkupService markupService;
    private final HotelBookingService bookingService;

    /** Which suppliers are on, and why the others are off. Never returns secrets. */
    @GetMapping("/suppliers")
    public Map<String, Object> suppliers() {
        List<Map<String, Object>> list = registry.all().stream().map(a -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("supplier", a.supplier().name());
            m.put("active", a.isActive());
            m.put("inactiveReason", a.inactiveReason());
            if (a instanceof LiteApiHotelAdapter l && a.isActive()) {
                m.put("sandboxKey", l.isSandboxKey());
                m.put("paymentMethod", props.getLiteapi().getPaymentMethod());
            }
            return m;
        }).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("hotelsEnabled", props.isEnabled());
        out.put("primary", props.getPrimary());
        out.put("defaultMarkupPercent", props.getMarkup().getDefaultPercent());
        out.put("minMarkupPaise", props.getMarkup().getMinPaise());
        out.put("suppliers", list);
        return out;
    }

    @GetMapping("/bookings")
    public Page<HotelBooking> bookings(@RequestParam(required = false) HotelBookingStatus status,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "50") int size) {
        PageRequest pr = PageRequest.of(page, Math.min(size, 200));
        return status == null
                ? bookingRepository.findAllByOrderByCreatedAtDesc(pr)
                : bookingRepository.findByStatusOrderByCreatedAtDesc(status, pr);
    }

    /** Finish a PAID booking stuck mid-way, or retry the refund of a FAILED one. */
    @PostMapping("/bookings/{id}/retry")
    public HotelBooking retry(@PathVariable UUID id) {
        return bookingService.adminRetry(id);
    }

    @GetMapping("/markup-rules")
    public List<MarkupRule> markupRules() {
        return markupRuleRepository.findAllByOrderByPriorityDescCreatedAtDesc();
    }

    @PostMapping("/markup-rules")
    public MarkupRule createRule(@RequestBody MarkupRule body) {
        if (body.getPercent() == null || body.getPercent().compareTo(BigDecimal.ZERO) < 0
                || body.getPercent().compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalArgumentException("percent must be 0-100");
        }
        if (body.getFixedPaise() != null && body.getFixedPaise() < 0) {
            throw new IllegalArgumentException("fixedPaise cannot be negative");
        }
        body.setId(null);
        body.setCreatedAt(null);
        if (body.getCity() != null && body.getCity().isBlank()) body.setCity(null);
        if (body.getCity() != null) body.setCity(body.getCity().trim());
        if (body.getFixedPaise() == null) body.setFixedPaise(0L);
        if (body.getPriority() == null) body.setPriority(0);
        if (body.getActive() == null) body.setActive(true);
        MarkupRule saved = markupRuleRepository.save(body);
        markupService.invalidate();
        return saved;
    }

    @DeleteMapping("/markup-rules/{id}")
    public ResponseEntity<Void> deleteRule(@PathVariable UUID id) {
        markupRuleRepository.deleteById(id);
        markupService.invalidate();
        return ResponseEntity.noContent().build();
    }
}
