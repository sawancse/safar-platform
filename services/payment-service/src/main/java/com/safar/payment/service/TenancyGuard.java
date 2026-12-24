package com.safar.payment.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

/** Rent auto-debit belongs to one tenancy: checks the caller and the rent with booking-service. */
@Component
@RequiredArgsConstructor
@Slf4j
public class TenancyGuard {

    private final RestTemplate restTemplate;

    @Value("${services.booking-service.url:http://localhost:8095}")
    private String bookingServiceUrl;

    /** Tenant, host or admin may look at it. */
    public void canView(Authentication auth, UUID tenancyId) {
        Map<?, ?> t = parties(tenancyId);
        if (!isAdmin(auth) && !is(auth, t.get("tenantId")) && !is(auth, t.get("hostId"))) throw notFound(tenancyId);
    }

    /** Only the tenant whose bank account is debited (or an admin) may cancel it. */
    public void canCancel(Authentication auth, UUID tenancyId) {
        if (!isAdmin(auth) && !is(auth, parties(tenancyId).get("tenantId"))) throw notFound(tenancyId);
    }

    /** Only the tenant sets it up, and only for the rent on the tenancy. Returns the tenant's id. */
    public UUID canCreate(Authentication auth, UUID tenancyId, long amountPaise) {
        Map<?, ?> t = parties(tenancyId);
        if (!is(auth, t.get("tenantId"))) throw notFound(tenancyId);
        if (amountPaise <= 0 || (amountPaise != paise(t, "monthlyRentPaise") && amountPaise != paise(t, "totalMonthlyPaise"))) {
            log.warn("Auto-debit of {} paise refused for tenancy {}: not its rent", amountPaise, tenancyId);
            throw new IllegalArgumentException("The amount doesn't match the monthly rent. Please refresh the page and try again");
        }
        return UUID.fromString(auth.getName());
    }

    public static boolean isAdmin(Authentication auth) {
        return auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    /** Payouts send real money out, so only an admin may start or retry one. */
    public static void requireAdmin(Authentication auth) {
        if (!isAdmin(auth)) throw new AccessDeniedException("Admin access required");
    }

    /** Payout history shows a host's income: only that host or an admin may see it. */
    public static void requireHostOrAdmin(Authentication auth, UUID hostId) {
        if (!is(auth, hostId) && !isAdmin(auth)) throw new AccessDeniedException("You can only see your own payouts");
    }

    private Map<?, ?> parties(UUID tenancyId) {
        try {
            Map<?, ?> body = restTemplate.getForObject(
                    bookingServiceUrl + "/api/v1/internal/pg-tenancies/{id}/parties", Map.class, tenancyId);
            if (body != null && body.get("tenantId") != null) return body;
        } catch (HttpClientErrorException.NotFound e) {
            throw notFound(tenancyId);
        } catch (Exception e) {
            log.error("Tenancy check failed for {}: {}", tenancyId, e.getMessage());
        }
        throw new IllegalStateException("We couldn't check this tenancy right now, please try again");
    }

    private static boolean is(Authentication auth, Object userId) {
        return userId != null && auth.getName().equals(userId.toString());
    }

    private static long paise(Map<?, ?> t, String key) {
        return t.get(key) instanceof Number n ? n.longValue() : 0;
    }

    private static NoSuchElementException notFound(UUID tenancyId) {
        return new NoSuchElementException("Tenancy not found: " + tenancyId);
    }
}
