package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.dto.UpdateServiceListingRequest;
import com.safar.services.entity.DriverAttributes;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.enums.ServiceListingStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.PartnerVendorRepository;
import com.safar.services.repository.ServiceListingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A live listing's rename waits for an admin; a driver's offer must be current and carry no phone number. */
class ListingNameAndOfferTest {

    final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    final ServiceListingRepository repo = mock(ServiceListingRepository.class);
    final PartnerVendorRepository vendors = mock(PartnerVendorRepository.class);
    final ServiceListingService service = new ServiceListingService(repo, mock(ServiceListingPublishValidator.class),
            mock(VendorBankService.class), json, mock(ResilientKafkaService.class), vendors, mock(UserClient.class),
            mock(EventBookingRepository.class), mock(KycDocumentService.class), mock(CookVendorService.class));
    final UUID owner = UUID.randomUUID();
    final DriverAttributes l = new DriverAttributes();

    @BeforeEach
    void setUp() {
        l.setId(UUID.randomUUID());
        l.setVendorUserId(owner);
        l.setBusinessName("Old name");
        l.setVendorSlug("old-name");
        l.setStatus(ServiceListingStatus.VERIFIED);
        when(repo.findById(l.getId())).thenReturn(Optional.of(l));
        when(repo.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    void rename(String name) {
        service.update(l.getId(), json.convertValue(Map.of("businessName", name), UpdateServiceListingRequest.class), owner);
    }

    @Test
    void renameWaitsForAnAdminAndKeepsTheLink() {
        PartnerVendor v = new PartnerVendor();
        when(vendors.findByServiceListingId(l.getId())).thenReturn(Optional.of(v));
        rename("  New   Cars ");
        assertThat(l.getBusinessName()).isEqualTo("Old name");
        assertThat(l.getHasPendingChanges()).isTrue();
        service.approvePendingChanges(l.getId(), UUID.randomUUID());
        assertThat(l.getBusinessName()).isEqualTo("New Cars");
        assertThat(l.getVendorSlug()).isEqualTo("old-name");
        assertThat(v.getBusinessName()).isEqualTo("New Cars");
    }

    @Test
    void typingTheLiveNameBackWithdrawsTheRequest() {
        rename("New Cars");
        rename("Old name");
        assertThat(l.getHasPendingChanges()).isFalse();
        assertThat(l.getPendingChanges()).isNull();
    }

    @Test
    void refusesBlankNamesAndPhoneNumbers() {
        assertThatThrownBy(() -> rename("  ")).hasMessageContaining("3 to 100");
        assertThatThrownBy(() -> rename("Cars 9876543210")).hasMessageContaining("phone number");
    }

    @Test
    void offerMustNotBeOverOrCarryAPhoneNumber() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        assertThatThrownBy(() -> offer("Diwali offer", today.minusDays(5), today.minusDays(1))).hasMessageContaining("already passed");
        assertThatThrownBy(() -> offer("Call 9876543210", today, today.plusDays(5))).hasMessageContaining("phone number");
        offer("Diwali offer", today.minusDays(1), today);
        assertThat(l.getRateCard()).containsKey("offer");
    }

    void offer(String title, LocalDate from, LocalDate to) {
        service.updateDriverRates(l.getId(), Map.of("cars", List.of(DriverRateCardTest.innovaPerKm()), "offer",
                Map.of("title", title, "percentOff", 10, "from", from.toString(), "to", to.toString())), owner);
    }
}
