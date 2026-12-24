package com.safar.services.controller;

import com.safar.services.repository.ChefBookingRepository;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.service.OnlinePaymentDue;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Service-to-service only: the API gateway blocks every "internal" path. */
@RestController
@RequestMapping("/api/v1/internal/service-bookings")
@RequiredArgsConstructor
public class InternalPaymentDueController {

    private final EventBookingRepository eventRepo;
    private final ChefBookingRepository chefRepo;

    /** Amounts payment-service may charge online for this booking now (404 = not a service booking). */
    @GetMapping("/{id}/online-payment-due")
    public ResponseEntity<Map<String, List<Long>>> onlinePaymentDue(@PathVariable UUID id) {
        return eventRepo.findById(id).map(OnlinePaymentDue::amounts)
                .or(() -> chefRepo.findById(id).map(OnlinePaymentDue::amounts))
                .map(a -> ResponseEntity.ok(Map.of("amountsPaise", a)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
