package com.safar.services.scheduler;

import com.safar.services.entity.enums.VerificationStatus;
import com.safar.services.repository.ChefProfileRepository;
import com.safar.services.service.CookVendorService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Cooks from before V66 get their row in the vendor directory. Does nothing once they have one. */
@Component
@RequiredArgsConstructor
@Slf4j
public class CookVendorBackfill {

    private final ChefProfileRepository cooks;
    private final CookVendorService cookVendors;

    @EventListener(ApplicationReadyEvent.class)
    public void run() {
        cooks.findAll().stream().filter(c -> c.getVerificationStatus() == VerificationStatus.VERIFIED).forEach(c -> {
            try {
                cookVendors.vendorOf(c);
            } catch (Exception e) {
                log.warn("Cook {} has no vendor row yet: {}", c.getId(), e.getMessage());
            }
        });
    }
}
