package com.safar.services.service;

import com.safar.services.entity.ServiceListing;
import com.safar.services.service.ServiceCoverage.Status;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServiceCoverageTest {

    private static ServiceListing listing(String homeCity, List<String> cities, List<String> pins, boolean outstation) {
        ServiceListing l = new ServiceListing();
        l.setHomeCity(homeCity);
        l.setCities(cities);
        l.setServicePincodes(pins);
        l.setOutstationCapable(outstation);
        return l;
    }

    @Test
    void noAreaConfigured_servesEverywhere() {
        assertThat(ServiceCoverage.check(listing(null, null, null, false), "Mumbai", null).status())
                .isEqualTo(Status.SERVED);
    }

    @Test
    void cityOnly_matchesHomeCityAndExtraCities_withAliases() {
        ServiceListing l = listing("Bangalore", List.of("Mysore"), null, false);
        assertThat(ServiceCoverage.check(l, "bengaluru", null).status()).isEqualTo(Status.SERVED);
        assertThat(ServiceCoverage.check(l, " MYSORE ", null).status()).isEqualTo(Status.SERVED);
        assertThat(ServiceCoverage.check(l, "Mumbai", null).status()).isEqualTo(Status.NOT_SERVED);
    }

    @Test
    void outstationVendor_missBecomesOnRequest() {
        ServiceListing l = listing("Bangalore", null, null, true);
        assertThat(ServiceCoverage.check(l, "Chennai", null).status()).isEqualTo(Status.ON_REQUEST);
    }

    @Test
    void pincodeList_isAuthoritativeWhenPincodeGiven() {
        ServiceListing l = listing("Bangalore", null, List.of("560087", "560037"), false);
        assertThat(ServiceCoverage.check(l, "Bangalore", "560087").status()).isEqualTo(Status.SERVED);
        assertThat(ServiceCoverage.check(l, "Bangalore", "560001").status()).isEqualTo(Status.NOT_SERVED);
        // City matches but vendor restricts by pincode → ask for pincode
        assertThat(ServiceCoverage.check(l, "Bangalore", null).status()).isEqualTo(Status.NEED_LOCATION);
        // Different city, no pincode → plain miss
        assertThat(ServiceCoverage.check(l, "Delhi", null).status()).isEqualTo(Status.NOT_SERVED);
    }

    @Test
    void pincodeWithoutVendorPinList_fallsBackToCity() {
        ServiceListing l = listing("Bangalore", null, List.of(), false);
        assertThat(ServiceCoverage.check(l, "Bangalore", "560087").status()).isEqualTo(Status.SERVED);
        assertThat(ServiceCoverage.check(l, null, "560087").status()).isEqualTo(Status.NEED_LOCATION);
        assertThat(ServiceCoverage.check(l, null, null).status()).isEqualTo(Status.NEED_LOCATION);
    }

    @Test
    void invalidCustomerPincode_isIgnored() {
        ServiceListing l = listing("Bangalore", null, List.of("560087"), false);
        // "12" isn't a pincode → treated as absent, city decides (needs pincode)
        assertThat(ServiceCoverage.check(l, "Bangalore", "12").status()).isEqualTo(Status.NEED_LOCATION);
    }

    @Test
    void cleanPincodes_trimsDedupesAndRejectsInvalid() {
        assertThat(ServiceCoverage.cleanPincodes(List.of(" 560087", "560087", "", "560 037")))
                .containsExactly("560087", "560037");
        assertThatThrownBy(() -> ServiceCoverage.cleanPincodes(List.of("560087", "abc", "012345")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("abc")
                .hasMessageContaining("012345");
        assertThat(ServiceCoverage.cleanPincodes(null)).isNull();
    }

    @Test
    void tribeniganjAndTriveniganjAreTheSameTown() {
        assertThat(ServiceCoverage.cityNames(" Tribeniganj ")).containsExactlyInAnyOrder("tribeniganj", "triveniganj");
        assertThat(ServiceCoverage.cityNames("TRIVENIGANJ")).containsExactlyInAnyOrder("tribeniganj", "triveniganj");
        assertThat(ServiceCoverage.cityNames("Bengaluru")).contains("bangalore", "bengaluru");
        assertThat(ServiceCoverage.normalizeCity(" Devghar ")).isEqualTo(ServiceCoverage.normalizeCity("Deoghar"));
        assertThat(ServiceCoverage.normalizeCity("Mysuru")).isEqualTo("mysore");
        assertThat(ServiceCoverage.normalizeCity("Devgarh")).isEqualTo("devgarh");
        assertThat(ServiceCoverage.cityNames("Supaul")).containsExactly("supaul");
        assertThat(ServiceCoverage.cityNames(" ")).isEmpty();
    }

    @Test
    void theAssignListAsksForEveryNameOfTheTown() {
        var repo = org.mockito.Mockito.mock(com.safar.services.repository.PartnerVendorRepository.class);
        new PartnerVendorService(repo).findEligible(com.safar.services.entity.enums.VendorServiceType.PANDIT_PUJA, "Tribeniganj");
        var names = org.mockito.ArgumentCaptor.forClass(String[].class);
        org.mockito.Mockito.verify(repo).findEligible(org.mockito.ArgumentMatchers.eq("PANDIT_PUJA"), names.capture());
        assertThat(names.getValue()).containsExactlyInAnyOrder("tribeniganj", "triveniganj");
    }
}
