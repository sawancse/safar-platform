package com.safar.payment.service;

import com.safar.payment.controller.PaymentController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TenancyGuardTest {

    private final RestTemplate rest = mock(RestTemplate.class);
    private final TenancyGuard guard = new TenancyGuard(rest);
    private final UUID id = UUID.randomUUID(), tenantId = UUID.randomUUID(), hostId = UUID.randomUUID();

    private static Authentication login(UUID user, String role) {
        return new UsernamePasswordAuthenticationToken(user.toString(), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role)));
    }

    @BeforeEach
    void setUp() {
        when(rest.getForObject(anyString(), eq(Map.class), eq(id))).thenReturn(Map.of("tenantId", tenantId.toString(),
                "hostId", hostId.toString(), "monthlyRentPaise", 800000, "totalMonthlyPaise", 850000));
    }

    @Test
    void create_onlyTheTenantAndOnlyForTheRent() {
        assertThat(guard.canCreate(login(tenantId, "GUEST"), id, 800000)).isEqualTo(tenantId);
        assertThat(guard.canCreate(login(tenantId, "GUEST"), id, 850000)).isEqualTo(tenantId);
        assertThatThrownBy(() -> guard.canCreate(login(tenantId, "GUEST"), id, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> guard.canCreate(login(hostId, "HOST"), id, 800000)).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void viewAndCancel() {
        assertThatCode(() -> guard.canView(login(hostId, "HOST"), id)).doesNotThrowAnyException();
        assertThatCode(() -> guard.canCancel(login(tenantId, "GUEST"), id)).doesNotThrowAnyException();
        assertThatCode(() -> guard.canCancel(login(UUID.randomUUID(), "ADMIN"), id)).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.canCancel(login(hostId, "HOST"), id)).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> guard.canView(login(UUID.randomUUID(), "GUEST"), id)).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void refusesWhenTheTenancyCannotBeChecked() {
        when(rest.getForObject(anyString(), eq(Map.class), eq(id))).thenThrow(new ResourceAccessException("down"));
        assertThatThrownBy(() -> guard.canView(login(tenantId, "GUEST"), id)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void settlementPayout_adminOnly() {
        var payments = mock(BookingPaymentService.class);
        var controller = new PaymentController(null, payments, null);
        assertThatThrownBy(() -> controller.settlementPayout(login(hostId, "HOST"), id, hostId, 100L, "a@upi"))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(payments);
    }
}
