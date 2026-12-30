package com.safar.services.service;

import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.repository.ChefBookingRepository;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.ServiceListingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class VendorCommissionTest {

    final CommissionRules rules = mock(CommissionRules.class);
    final EventBookingRepository events = mock(EventBookingRepository.class);
    final ChefBookingRepository home = mock(ChefBookingRepository.class);
    final VendorCommission commission = new VendorCommission(rules, mock(ServiceListingRepository.class), events, home);
    final PartnerVendor special = PartnerVendor.builder().id(UUID.randomUUID()).build();
    final PartnerVendor normal = PartnerVendor.builder().id(UUID.randomUUID()).build();
    final EventBooking b = new EventBooking();

    @BeforeEach
    void setUp() {
        b.setId(UUID.randomUUID());
        b.setTotalAmountPaise(413_000L);
        b.setPlatformFeePaise(61_950L);   // 15%
        b.setChefEarningsPaise(351_050L);
        when(rules.vendorRate(special.getId())).thenReturn(Optional.of(new BigDecimal("8.00")));
        when(events.findById(b.getId())).thenReturn(Optional.of(b));
    }

    @Test
    void aVendorWithAnOwnRateChangesTheSplit_notTheCustomersPrice() {
        commission.given(b, special);
        assertThat(b.getPlatformFeePaise()).isEqualTo(33_040);
        assertThat(VendorPayout.defaultFor(b)).isEqualTo(379_960);
        assertThat(b.getTotalAmountPaise()).isEqualTo(413_000);
    }

    @Test
    void theNextVendorDoesNotInheritIt() {
        commission.given(b, special);
        commission.given(b, normal);
        assertThat(b.getPlatformFeePaise()).isEqualTo(61_950);
        assertThat(b.getChefEarningsPaise()).isEqualTo(351_050);
        commission.given(b, special);
        commission.takenBack(b.getId());
        assertThat(b.getPlatformFeePaise()).isEqualTo(61_950);
        assertThat(b.getStandardCommissionPct()).isNull();
    }

    @Test
    void withoutAnOwnRateNothingIsTouched() {
        commission.given(b, normal);
        verify(events, never()).save(any());
        b.setPlatformFeePaise(null);
        commission.given(b, special);
        assertThat(b.getPlatformFeePaise()).isNull();
    }

    @Test
    void cookAtHome_changesTheRealBookingToo() {
        ChefBooking h = new ChefBooking();
        h.setId(b.getId());
        h.setTotalAmountPaise(413_000L);
        h.setPlatformFeePaise(61_950L);
        when(home.findById(b.getId())).thenReturn(Optional.of(h));
        commission.given(b, special);
        assertThat(h.getPlatformFeePaise()).isEqualTo(33_040);
        assertThat(h.getChefEarningsPaise()).isEqualTo(379_960);
        assertThat(h.getStandardCommissionPct()).isEqualByComparingTo("15");
        verify(events, never()).save(any());
    }

    @Test
    void aBookingKeepsItsRateWhenThePriceIsSettledLater() {
        assertThat(CommissionRateService.agreedRate(b)).isEqualByComparingTo("15");
        b.setTotalAmountPaise(0L);
        assertThat(CommissionRateService.agreedRate(b)).isNull();
    }
}
