package com.safar.services.controller;

import com.safar.services.entity.ChefProfile;
import com.safar.services.repository.ChefBookingRepository;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.service.ChefProfileService;
import com.safar.services.service.EventBookingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Phone numbers and other private details must not reach people who are not entitled to them. */
class ContactPrivacyTest {

    private final ChefProfileService profiles = mock(ChefProfileService.class);
    private final ChefBookingRepository bookings = mock(ChefBookingRepository.class);
    private final EventBookingRepository events = mock(EventBookingRepository.class);
    private final ChefProfileController controller = new ChefProfileController(profiles, bookings, events);

    private final UUID cookUser = UUID.randomUUID();
    private final ChefProfile chef = ChefProfile.builder().id(UUID.randomUUID()).userId(cookUser).name("Asha")
            .phone("9000000000").email("cook@example.com").idProofNumber("ID1").bankAccountNumber("123")
            .bankIfsc("IFSC").referralCode("REF").build();

    @BeforeEach
    void setUp() {
        when(profiles.getProfile(chef.getId())).thenReturn(chef);
    }

    private static Authentication login(UUID user, String role) {
        return new UsernamePasswordAuthenticationToken(user.toString(), null, List.of(new SimpleGrantedAuthority(role)));
    }

    private static void assertPrivate(ChefProfile p) {
        assertThat(p.getName()).isEqualTo("Asha");
        assertThat(p.getPhone()).isNull();
        assertThat(p.getEmail()).isNull();
        assertThat(p.getIdProofNumber()).isNull();
        assertThat(p.getBankAccountNumber()).isNull();
        assertThat(p.getBankIfsc()).isNull();
        assertThat(p.getReferralCode()).isNull();
    }

    @Test
    void strangersAndUnpaidCustomers_seeNoContact() {
        assertPrivate(controller.getProfile(chef.getId(), null).getBody());
        assertPrivate(controller.getProfile(chef.getId(), login(UUID.randomUUID(), "ROLE_GUEST")).getBody());
        assertThat(chef.getPhone()).as("stored record untouched").isEqualTo("9000000000");
    }

    @Test
    void listAndSearch_seeNoContact() {
        when(profiles.browseChefs(any(), any())).thenReturn(new PageImpl<>(List.of(chef)));
        when(profiles.searchChefs(any(), any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of(chef)));
        assertPrivate(controller.browseChefs(null, PageRequest.of(0, 5)).getBody().getContent().get(0));
        assertPrivate(controller.searchChefs(null, null, null, null, null, null, null, 0, 5)
                .getBody().getContent().get(0));
    }

    @Test
    void paidCustomerCookAndAdmin_seePhoneButNotBank() {
        UUID paidCook = UUID.randomUUID();
        UUID paidEvent = UUID.randomUUID();
        when(bookings.existsPaidBooking(eq(chef.getId()), eq(paidCook), any())).thenReturn(true);
        when(events.existsPaidCookBooking(eq(chef.getId()), eq(paidEvent), any())).thenReturn(true);
        for (Authentication a : List.of(login(paidCook, "ROLE_GUEST"), login(paidEvent, "ROLE_GUEST"),
                login(cookUser, "ROLE_HOST"), login(UUID.randomUUID(), "ROLE_ADMIN"))) {
            ChefProfile p = controller.getProfile(chef.getId(), a).getBody();
            assertThat(p.getPhone()).isEqualTo("9000000000");
            assertThat(p.getBankAccountNumber()).isNull();
        }
    }

    @Test
    void allBookingsList_isAdminOnly() {
        EventBookingService service = mock(EventBookingService.class);
        EventBookingController c = new EventBookingController(service, null, null, null, null, null, null, null, null, null);
        assertThatThrownBy(() -> c.browse(PageRequest.of(0, 5), login(UUID.randomUUID(), "ROLE_GUEST")))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(service);
        c.browse(PageRequest.of(0, 5), login(UUID.randomUUID(), "ROLE_ADMIN"));
        verify(service).browseEvents(any());
    }
}
