package com.safar.payment.service;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Money kept after a cancellation belongs to BhramanKaro, never to the host. */
class PayoutEligibilityTest {

    final RestTemplate rest = mock(RestTemplate.class);
    final PayoutEligibility eligibility = new PayoutEligibility(rest);
    final UUID id = UUID.randomUUID();

    @Test
    void aCancelledStayIsNeverPayable() {
        when(rest.getForObject(anyString(), eq(Map.class), eq(id)))
                .thenReturn(Map.of("status", "CANCELLED", "checkOut", "2026-01-01T11:00:00"));
        assertThat(eligibility.eligibleAt(id)).isEmpty();
        assertThatThrownBy(() -> eligibility.requireNotCancelled(id)).hasMessageContaining("belongs to BhramanKaro");
    }

    @Test
    void aFinishedStayIs() {
        when(rest.getForObject(anyString(), eq(Map.class), eq(id)))
                .thenReturn(Map.of("status", "COMPLETED", "checkOut", "2026-01-01T11:00:00"));
        assertThat(eligibility.eligibleAt(id)).isPresent();
        assertThatCode(() -> eligibility.requireNotCancelled(id)).doesNotThrowAnyException();
    }

    @Test
    void unknownStatusRefuses_butOtherKindsOfBookingPass() {
        when(rest.getForObject(anyString(), eq(Map.class), eq(id))).thenThrow(new ResourceAccessException("down"));
        assertThatThrownBy(() -> eligibility.requireNotCancelled(id)).isInstanceOf(IllegalStateException.class);
        reset(rest);
        when(rest.getForObject(anyString(), eq(Map.class), eq(id)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "", null, null, null));
        assertThatCode(() -> eligibility.requireNotCancelled(id)).doesNotThrowAnyException();
    }
}
