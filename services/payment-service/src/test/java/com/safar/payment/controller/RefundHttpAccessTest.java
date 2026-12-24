package com.safar.payment.controller;

import com.safar.payment.config.SecurityConfig;
import com.safar.payment.security.JwtAuthFilter;
import com.safar.payment.security.JwtUtil;
import com.safar.payment.service.*;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real requests with real tokens through the security filters: only an admin may start a refund. */
@WebMvcTest({SettlementController.class, DonationController.class})
@Import({SecurityConfig.class, JwtAuthFilter.class, JwtUtil.class})
@TestPropertySource(properties = "jwt.secret=" + RefundHttpAccessTest.SECRET)
class RefundHttpAccessTest {

    static final String SECRET = "dGVzdC1vbmx5LXNlY3JldC10ZXN0LW9ubHktc2VjcmV0LXRlc3Qtb25seS1zZWNyZXQtdGVzdC1vbmx5LXNlY3JldA==";

    @Autowired MockMvc mvc;
    @MockitoBean SettlementService settlementService;
    @MockitoBean EscrowService escrowService;
    @MockitoBean RefundService refundService;
    @MockitoBean LedgerService ledgerService;
    @MockitoBean FxService fxService;
    @MockitoBean CommissionService commissionService;
    @MockitoBean GstInvoiceService gstInvoiceService;
    @MockitoBean DonationService donationService;

    private static String token(String role) {
        return "Bearer " + Jwts.builder().subject(UUID.randomUUID().toString()).claim("role", role)
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(Base64.getDecoder().decode(SECRET))).compact();
    }

    private int refund(String role) throws Exception {
        String body = "{\"paymentId\":\"" + UUID.randomUUID() + "\",\"amountPaise\":100,\"reason\":\"x\",\"refundType\":\"DISPUTE\"}";
        var req = post("/api/v1/payments/refund").contentType(MediaType.APPLICATION_JSON).content(body);
        if (role != null) req.header("Authorization", token(role));
        return mvc.perform(req).andReturn().getResponse().getStatus();
    }

    @Test
    void onlyAnAdminCanStartARefund() throws Exception {
        org.junit.jupiter.api.Assertions.assertEquals(401, refund(null));
        org.junit.jupiter.api.Assertions.assertEquals(403, refund("GUEST"));
        org.junit.jupiter.api.Assertions.assertEquals(403, refund("HOST"));
        verifyNoInteractions(refundService);
        org.junit.jupiter.api.Assertions.assertEquals(201, refund("ADMIN"));
        verify(refundService).initiateRefund(any());
    }

    @Test
    void onlyAnAdminSeesAllDonations() throws Exception {
        mvc.perform(get("/api/v1/donations/admin").header("Authorization", token("GUEST"))).andExpect(status().isForbidden());
        verifyNoInteractions(donationService);
        mvc.perform(get("/api/v1/donations/admin").header("Authorization", token("ADMIN"))).andExpect(status().isOk());
    }
}
