package com.safar.payment.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The browser sends the amount to pay, so check it against the booking before any money is
 * taken. Without this a customer could pay Re 1 and have a stay confirmed.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PaymentAmountGuard {

    private final RestTemplate restTemplate;

    @Value("${services.booking-service.url:http://localhost:8095}")
    private String bookingServiceUrl;
    @Value("${services.services-service.url:http://localhost:8093}")
    private String servicesServiceUrl;

    /**
     * @throws IllegalArgumentException the amount is not what is due (400)
     * @throws IllegalStateException    the booking could not be checked; nothing was charged (409)
     */
    public void check(UUID bookingId, long amountPaise) {
        List<Long> due = due(bookingServiceUrl + "/api/v1/internal/bookings/{id}/online-payment-due", bookingId);
        if (due == null) due = due(servicesServiceUrl + "/api/v1/internal/service-bookings/{id}/online-payment-due", bookingId);
        if (due == null) throw new IllegalArgumentException("Booking not found");
        if (due.isEmpty()) {
            log.warn("Payment of {} paise refused for booking {}: nothing is due", amountPaise, bookingId);
            throw new IllegalArgumentException("Nothing can be paid online for this booking right now");
        }
        if (!due.contains(amountPaise)) {
            log.warn("Payment of {} paise refused for booking {}: due {}", amountPaise, bookingId, due);
            throw new IllegalArgumentException("The amount due has changed. Please refresh the page and try again");
        }
    }

    /** Amounts due, or null when the service doesn't know this booking. */
    private List<Long> due(String url, UUID bookingId) {
        try {
            Map<?, ?> body = restTemplate.getForObject(url, Map.class, bookingId);
            if (body != null && body.get("amountsPaise") instanceof List<?> l) {
                return l.stream().map(n -> ((Number) n).longValue()).toList();
            }
            log.error("Unexpected payment-due answer for booking {}", bookingId);
        } catch (HttpClientErrorException.NotFound e) {
            return null;
        } catch (Exception e) {
            log.error("Payment-due check failed for booking {}: {}", bookingId, e.getMessage());
        }
        throw new IllegalStateException("We couldn't check this booking right now. Nothing was charged, please try again");
    }
}
