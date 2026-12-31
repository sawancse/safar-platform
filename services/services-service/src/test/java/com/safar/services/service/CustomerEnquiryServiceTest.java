package com.safar.services.service;

import com.safar.services.service.CustomerEnquiryService.Request;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CustomerEnquiryServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ResilientKafkaService kafka = mock(ResilientKafkaService.class);
    private final CustomerEnquiryService service = new CustomerEnquiryService(jdbc, kafka);

    private static Request ask(String name, String phone, String type, String city, LocalDate on, UUID listing) {
        return new Request(name, phone, type, city, on, " Need <b>2 cars</b> ", listing, "/services", "whatsapp", null, null, "asha@example.com", " Triveniganj 852139 ");
    }

    @Test
    void savesTheRequestAndAlertsStaff() {
        UUID listing = UUID.randomUUID();
        when(jdbc.queryForList(contains("VERIFIED"), eq(String.class), eq(listing))).thenReturn(List.of("Manoj Car Rental"));
        when(jdbc.queryForObject(startsWith("insert"), eq(Long.class), any(Object[].class))).thenReturn(7L);
        service.create(ask(" Asha ", "098765 43210", "DRIVER_HIRE", "Supaul", LocalDate.now().plusDays(9), listing));
        verify(jdbc).queryForObject(startsWith("insert"), eq(Long.class), eq("Asha"), eq("+919876543210"), eq("DRIVER_HIRE"),
                eq("Supaul"), any(), eq("Need b 2 cars /b"), eq(listing), eq("/services"), eq("whatsapp"), isNull(), isNull(), eq("asha@example.com"), eq("Triveniganj 852139"));
        verify(kafka).send(eq("customer.enquiry.created"), eq("7"), contains("Manoj Car Rental"));
        verify(kafka).send(any(), any(), contains("\"area\":\"Triveniganj 852139\""));
    }

    @Test
    void ignoresAVendorThatIsNotLive() {
        UUID listing = UUID.randomUUID();
        service.create(ask("Asha", "9876543210", "PANDIT", "Patna", null, listing));
        verify(jdbc).queryForObject(startsWith("insert"), eq(Long.class), any(), any(), any(), any(), isNull(), any(), isNull(),
                any(), any(), any(), any(), any(), any());
    }

    @Test
    void aFailedAlertDoesNotLoseTheRequest() {
        doThrow(new IllegalStateException("down")).when(kafka).send(any(), any(), any());
        assertThatCode(() -> service.create(ask("Asha", "9876543210", "STAY", "Patna", null, null))).doesNotThrowAnyException();
    }

    @Test
    void refusesBadDetails() {
        assertThatThrownBy(() -> service.create(ask(" ", "9876543210", "STAY", "Patna", null, null))).hasMessageContaining("name");
        assertThatThrownBy(() -> service.create(ask("Asha", "12345", "STAY", "Patna", null, null))).hasMessageContaining("mobile number");
        assertThatThrownBy(() -> service.create(ask("Asha", "9876543210", "LOAN", "Patna", null, null))).hasMessageContaining("what you need");
        assertThatThrownBy(() -> service.create(ask("Asha", "9876543210", "STAY", " ", null, null))).hasMessageContaining("city");
        assertThatThrownBy(() -> service.create(ask("Asha", "9876543210", "STAY", "Patna", LocalDate.now().minusDays(3), null))).hasMessageContaining("date");
        verifyNoInteractions(jdbc, kafka);
    }

    @Test
    void emailIsOptionalButMustBeValid() {
        service.create(new Request("Asha", "9876543210", "STAY", "Patna", null, null, null, null, null, null, null, " ", " "));
        verify(jdbc).queryForObject(startsWith("insert"), eq(Long.class), any(), any(), any(), any(), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull());
        clearInvocations(jdbc);
        assertThatThrownBy(() -> service.create(new Request("Asha", "9876543210", "STAY", "Patna", null, null, null, null, null, null, null, "asha@", null)))
                .hasMessageContaining("email");
        verifyNoInteractions(jdbc);
    }

    @Test
    void limitsRepeatsAndUnknownStatuses() {
        when(jdbc.queryForObject(contains("phone = ?"), eq(Integer.class), any(Object[].class))).thenReturn(5);
        assertThatThrownBy(() -> service.create(ask("Asha", "9876543210", "STAY", "Patna", null, null))).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(kafka);
        assertThatThrownBy(() -> service.update(1, "DELETED", null)).isInstanceOf(IllegalArgumentException.class);
    }
}
