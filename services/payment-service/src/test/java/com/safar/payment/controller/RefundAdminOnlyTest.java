package com.safar.payment.controller;

import com.safar.payment.dto.RefundRequest;
import com.safar.payment.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/** A refund sends real money: a guest or host must not be able to start one. */
class RefundAdminOnlyTest {

    private final SettlementService settlements = mock(SettlementService.class);
    private final EscrowService escrow = mock(EscrowService.class);
    private final RefundService refunds = mock(RefundService.class);
    private final LedgerService ledger = mock(LedgerService.class);
    private final SettlementController controller =
            new SettlementController(settlements, escrow, refunds, ledger, null, null, null);
    private final UUID id = UUID.randomUUID();
    private final RefundRequest request = new RefundRequest(id, id, 100L, "x", "FULL_CANCELLATION");

    private static Authentication login(String role) {
        return new UsernamePasswordAuthenticationToken(UUID.randomUUID().toString(), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role)));
    }

    @Test
    void guestsAndHostsAreRefused() {
        for (String role : List.of("GUEST", "HOST")) {
            Authentication a = login(role);
            assertThatThrownBy(() -> controller.initiateRefund(a, request)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.getRefunds(a, id)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.getLedger(a, id)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.getEscrowStatus(a, id)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.getSettlement(a, id)).isInstanceOf(AccessDeniedException.class);
        }
        verifyNoInteractions(settlements, escrow, refunds, ledger);
    }

    @Test
    void adminsStillCan() {
        controller.initiateRefund(login("ADMIN"), request);
        verify(refunds).initiateRefund(request);
    }
}
