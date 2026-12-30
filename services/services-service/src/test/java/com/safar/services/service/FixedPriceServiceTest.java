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
    private final CommissionRules rules = mock(CommissionRules.class);
    private final FixedPriceService service = new FixedPriceService(jdbc, rules);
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
    void aFlatRateComesBeforeTheRateForThePage() {
        stored("COMMISSION", "PANDIT_PUJA", 1_250);
        when(rules.flatRate("PANDIT_PUJA")).thenReturn(java.util.Optional.of(new java.math.BigDecimal("5.50")));
        assertThat(service.commission("PANDIT_PUJA", 400_000)).isEqualTo(22_000);
        assertThat(service.commissionAtAgreedRate("PANDIT_PUJA", 400_000L, 60_000L, 200_000)).isEqualTo(30_000);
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

    @Test
    void muhuratDatesAreAddedAndPastOnesLeaveTheList() {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        String soon = today.plusDays(30).toString();
        service.set("MUHURAT_DATE", soon, 1L, admin);
        verify(jdbc).update(startsWith("INSERT INTO services.fixed_price_overrides"), eq("MUHURAT_DATE"), eq(soon), eq(1L), eq(admin));
        stored("MUHURAT_DATE", soon, 1);
        assertThat(service.publicPrices().get("MUHURAT_DATE")).containsOnlyKeys(soon);
        stored("MUHURAT_DATE", today.minusDays(1).toString(), 1);
        assertThat(service.publicPrices()).doesNotContainKey("MUHURAT_DATE");
    }

    @Test
    void wrongDatesAndRatesAreRefused() {
        assertThatThrownBy(() -> service.set("MUHURAT_DATE", "14-02-2027", 1L, admin)).hasMessageContaining("Unknown date");
        assertThatThrownBy(() -> service.set("MUHURAT_DATE", "2020-02-14", 1L, admin)).hasMessageContaining("two years");
        for (long bad : new long[]{-100, 150, 10_100}) {
            assertThatThrownBy(() -> service.set("WEEKEND_PCT", "PANDIT_PUJA", bad, admin)).hasMessageContaining("whole number");
        }
        assertThatThrownBy(() -> service.set("MUHURAT_PCT", "DRIVER_HIRE", 1_000L, admin)).hasMessageContaining("Unknown price");
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }
}
