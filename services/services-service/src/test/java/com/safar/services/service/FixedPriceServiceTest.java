package com.safar.services.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import java.sql.ResultSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class FixedPriceServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final FixedPriceService service = new FixedPriceService(jdbc);
    private final UUID admin = UUID.randomUUID();

    private void stored(String kind, String key, long amount) {
        doAnswer(i -> {
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString(1)).thenReturn(kind);
            when(rs.getString(2)).thenReturn(key);
            when(rs.getLong(3)).thenReturn(amount);
            i.<RowCallbackHandler>getArgument(1).processRow(rs);
            return null;
        }).when(jdbc).query(anyString(), any(RowCallbackHandler.class));
    }

    @Test
    void commissionIs15PercentUntilAnAdminChangesIt() {
        assertThat(service.commission("PANDIT_PUJA", 413_000)).isEqualTo(61_950);
        stored("COMMISSION", "PANDIT_PUJA", 1_250);
        assertThat(service.commission("PANDIT_PUJA", 400_000)).isEqualTo(50_000);
        assertThat(service.commission("LIVE_MUSIC", 400_000)).isEqualTo(60_000);
    }

    @Test
    void aBookingKeepsTheRateItWasMadeWith() {
        stored("COMMISSION", "COOK_EVENT", 2_000);
        assertThat(service.commissionAtAgreedRate("COOK_EVENT", 1_234_567L, 185_185L, 2_000_000)).isEqualTo(300_000);
        assertThat(service.commissionAtAgreedRate("COOK_EVENT", 0L, 0L, 1_000_000)).isEqualTo(200_000);
    }

    @Test
    void commissionIsNotPublic() {
        assertThat(service.publicPrices()).doesNotContainKey("COMMISSION").containsKeys("PUJA", "CAKE_DESIGN", "FEE");
        assertThat(service.publicPrices().get("PUJA")).containsEntry("car_puja", 150_000L);
    }

    @Test
    void typingMistakesAreRefused() {
        for (long bad : new long[]{0, -100, 150_050, 100_000_100}) {
            assertThatThrownBy(() -> service.set("PUJA", "car_puja", bad, admin)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> service.set("COMMISSION", "PANDIT_PUJA", 5_001L, admin)).hasMessageContaining("50%");
        assertThatThrownBy(() -> service.set("PUJA", "nope", 100_000L, admin)).hasMessageContaining("Unknown price");
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void theStandardPriceIsNotStored() {
        stored("PUJA", "car_puja", 200_000);
        service.set("PUJA", "car_puja", 150_000L, admin);
        verify(jdbc).update(startsWith("DELETE"), eq("PUJA"), eq("car_puja"));
        verify(jdbc).update(contains("fixed_price_changes"), eq("PUJA"), eq("car_puja"), eq(200_000L), isNull(), eq(admin));
    }
}
