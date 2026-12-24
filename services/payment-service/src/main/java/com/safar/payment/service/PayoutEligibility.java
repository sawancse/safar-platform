package com.safar.payment.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * A host is payable once the guest has checked out and the dispute window has passed:
 * eligibleAt = booking.checkOut + payouts.dispute-window-days. Fails closed — if the
 * checkout date cannot be determined the line is simply not eligible.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PayoutEligibility {

    private final RestTemplate restTemplate;

    @Value("${services.booking-service.url:http://localhost:8095}")
    private String bookingServiceUrl;
    @Value("${payouts.dispute-window-days:2}")
    private int disputeWindowDays;

    /**
     * Money kept after a cancellation belongs to BhramanKaro, so a cancelled stay is never settled
     * to the host. Refuses when the status can't be checked; ids that aren't stays pass.
     */
    public void requireNotCancelled(UUID bookingId) {
        if (bookingId == null) return;
        Map<?, ?> b;
        try {
            b = restTemplate.getForObject(bookingServiceUrl + "/api/v1/internal/bookings/{id}", Map.class, bookingId);
        } catch (org.springframework.web.client.HttpClientErrorException.NotFound e) {
            return;
        } catch (Exception e) {
            throw new IllegalStateException("Couldn't check the booking's status, please try again");
        }
        if (b == null || b.get("status") == null) {
            throw new IllegalStateException("Couldn't check the booking's status, please try again");
        }
        if ("CANCELLED".equals(b.get("status"))) {
            throw new IllegalStateException("This booking was cancelled: money that was kept belongs to BhramanKaro, nothing goes to the host");
        }
    }

    @SuppressWarnings("unchecked")
    public Optional<OffsetDateTime> eligibleAt(UUID bookingId) {
        if (bookingId == null) return Optional.empty();
        try {
            Map<String, Object> b = restTemplate.getForObject(
                    bookingServiceUrl + "/api/v1/internal/bookings/{id}", Map.class, bookingId);
            if (b != null && "CANCELLED".equals(b.get("status"))) return Optional.empty();
            Object co = b == null ? null : b.get("checkOut");
            if (co == null) return Optional.empty();
            LocalDateTime checkOut = LocalDateTime.parse(co.toString());
            return Optional.of(checkOut.atZone(ZoneId.of("Asia/Kolkata")).toOffsetDateTime().plusDays(disputeWindowDays));
        } catch (Exception e) {
            log.warn("Could not determine checkout for booking {}: {}", bookingId, e.getMessage());
            return Optional.empty();
        }
    }
}
