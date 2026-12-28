package com.safar.services.service;

import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.enums.ServiceListingStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.ServiceListingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Which towns a vendor's "open requests" list asks for. */
@ExtendWith(MockitoExtension.class)
class OpenInquiryCityTest {

    @Mock EventBookingRepository eventRepo;
    @Mock ServiceListingRepository serviceListingRepo;
    @InjectMocks EventBookingService service;

    private String[] citiesAskedFor(String home, List<String> cities) {
        ServiceListing l = mock(ServiceListing.class);
        when(l.getStatus()).thenReturn(ServiceListingStatus.VERIFIED);
        when(l.getServiceType()).thenReturn("PANDIT");
        lenient().when(l.getHomeCity()).thenReturn(home);
        lenient().when(l.getCities()).thenReturn(cities);
        UUID vendor = UUID.randomUUID();
        when(serviceListingRepo.findByVendorUserId(vendor)).thenReturn(List.of(l));
        clearInvocations(eventRepo);
        service.getOpenInquiriesForVendor(vendor);
        ArgumentCaptor<String[]> asked = ArgumentCaptor.forClass(String[].class);
        verify(eventRepo).findOpenInquiries(any(), asked.capture());
        return asked.getValue();
    }

    @Test
    void asksForEverySpellingOfTheTown() {
        assertThat(citiesAskedFor("Triveniganj", List.of())).containsExactlyInAnyOrder("triveniganj", "tribeniganj");
        assertThat(citiesAskedFor("Patna", List.of(" Triveniganj ", "Supaul")))
                .containsExactlyInAnyOrder("triveniganj", "tribeniganj", "supaul", "patna");
    }

    @Test
    void theHomeTownCountsWhenOnlyOtherTownsAreListed() {
        assertThat(citiesAskedFor("Triveniganj", List.of("Supaul")))
                .containsExactlyInAnyOrder("supaul", "triveniganj", "tribeniganj");
        assertThat(citiesAskedFor(null, List.of("Supaul"))).containsExactly("supaul");
    }

    @Test
    void aVendorWithoutAnyTownStillSeesEverything() {
        assertThat(citiesAskedFor(null, null)).isEmpty();
    }
}
