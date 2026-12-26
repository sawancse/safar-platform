package com.safar.services.service;

import com.safar.services.service.WhatsAppConsentService.OptIn;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WhatsAppConsentServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final WhatsAppConsentService service = new WhatsAppConsentService(jdbc);

    @Test
    void storesTheExactConsentWordingWithANormalisedNumber() {
        service.optIn(new OptIn("098765 43210", " Sai <b>PG</b> ", " Sai.PG@Gmail.com ", "PG", " Hyderabad ", "500 081", "v1", "Footer!"));
        verify(jdbc).update(startsWith("insert"), eq("+919876543210"), eq("OPT_IN"), eq("Sai b PG /b"), eq("sai.pg@gmail.com"), eq("pg"),
                eq("Hyderabad"), eq("500081"), eq(WhatsAppConsentService.CONSENT_TEXTS.get("v1")), eq("footer"));
    }

    @Test
    void acceptsDrivers() {
        service.optIn(new OptIn("9876543210", "Ravi", null, "driver", null, null, "v1", null));
        verify(jdbc).update(startsWith("insert"), eq("+919876543210"), eq("OPT_IN"), eq("Ravi"), isNull(), eq("driver"),
                isNull(), isNull(), any(), eq("web"));
    }

    @Test
    void refusesWithoutConsentOrWithBadDetails() {
        assertThatThrownBy(() -> service.optIn(new OptIn("9876543210", "Sai", null, "pg", null, null, null, null))).hasMessageContaining("tick the box");
        assertThatThrownBy(() -> service.optIn(new OptIn("04012345678", "Sai", null, "pg", null, null, "v1", null))).hasMessageContaining("mobile number");
        assertThatThrownBy(() -> service.optIn(new OptIn("9876543210", " ", null, "pg", null, null, "v1", null))).hasMessageContaining("name");
        assertThatThrownBy(() -> service.optIn(new OptIn("9876543210", "Sai", null, "bank", null, null, "v1", null))).hasMessageContaining("type of business");
        assertThatThrownBy(() -> service.optIn(new OptIn("9876543210", "Sai", null, "pg", "Pune", "012345", "v1", null))).hasMessageContaining("PIN code");
        for (String bad : new String[]{"sai", "sai@gmail", "sai@@gmail.com", "sai gmail@x.com", "a@b.com,c@d.com"}) {
            assertThatThrownBy(() -> service.optIn(new OptIn("9876543210", "Sai", bad, "pg", null, null, "v1", null))).hasMessageContaining("email");
        }
        verifyNoInteractions(jdbc);
    }

    @Test
    void refusesRepeatedSubmissionsOfOneNumber() {
        when(jdbc.queryForObject(contains("phone = ?"), eq(Integer.class), any(Object[].class))).thenReturn(5);
        assertThatThrownBy(() -> service.optIn(new OptIn("9876543210", "Sai", null, "pg", null, null, "v1", null)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void optOutAlsoStopsManualInvites() {
        service.optOut("+91 98765 43210", null);
        verify(jdbc).update(startsWith("insert"), eq("+919876543210"), eq("OPT_OUT"), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), eq("web"));
        verify(jdbc).update(contains("NOT_INTERESTED"), eq("+919876543210"));
    }
}
