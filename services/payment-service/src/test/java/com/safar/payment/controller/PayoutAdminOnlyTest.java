package com.safar.payment.controller;

import com.safar.payment.dto.InitiatePayoutRequest;
import com.safar.payment.service.BookingPaymentService;
import com.safar.payment.service.HostPayoutService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/** Payouts send real money: guests and hosts must not be able to start or retry one. */
class PayoutAdminOnlyTest {

    private final BookingPaymentService payments = mock(BookingPaymentService.class);
    private final HostPayoutService hostPayouts = mock(HostPayoutService.class);
    private final PaymentController controller = new PaymentController(null, payments, null);
    private final HostPayoutController hostController = new HostPayoutController(hostPayouts);
    private final InitiatePayoutRequest request = mock(InitiatePayoutRequest.class);
    private final UUID id = UUID.randomUUID();

    private static Authentication login(String role) {
        return new UsernamePasswordAuthenticationToken(UUID.randomUUID().toString(), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role)));
    }

    @Test
    void guestsAndHostsAreRefused() {
        for (String role : List.of("GUEST", "HOST")) {
            Authentication auth = login(role);
            assertThatThrownBy(() -> controller.initiatePayout(auth, request)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.retryPayout(auth, id)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> hostController.executeTransfer(auth, id)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> hostController.retryPayout(auth, id)).isInstanceOf(AccessDeniedException.class);
        }
        verifyNoInteractions(payments, hostPayouts);
    }

    @Test
    void adminsStillCan() {
        Authentication admin = login("ADMIN");
        controller.initiatePayout(admin, request);
        controller.retryPayout(admin, id);
        hostController.executeTransfer(admin, id);
        hostController.retryPayout(admin, id);
        verify(payments).initiateHostPayout(any(), any(), any(), any());
        verify(payments).retryPayout(id);
        verify(hostPayouts).executeTransfer(id);
        verify(hostPayouts).retryPayout(id);
    }

    @Test
    void payoutHistory_onlyThatHostOrAnAdmin() {
        Pageable page = Pageable.unpaged();
        for (String role : List.of("GUEST", "HOST")) {
            Authentication other = login(role);
            assertThatThrownBy(() -> hostController.getPayouts(other, id, page)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> hostController.getPayoutSummary(other, id, 12, 2026)).isInstanceOf(AccessDeniedException.class);
        }
        verifyNoInteractions(hostPayouts);

        Authentication owner = new UsernamePasswordAuthenticationToken(id.toString(), null,
                List.of(new SimpleGrantedAuthority("ROLE_HOST")));
        for (Authentication auth : List.of(owner, login("ADMIN"))) {
            hostController.getPayouts(auth, id, page);
            hostController.getPayoutSummary(auth, id, 12, 2026);
        }
        verify(hostPayouts, times(2)).getPayouts(id, page);
        verify(hostPayouts, times(2)).getPayoutSummary(id, 12, 2026);
    }
}
