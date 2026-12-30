package com.safar.services.service;

import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AllVendorJobsTest {

    @Test
    void everyJobComesWithItsVendor_andADeletedVendorDoesNotBreakTheList() {
        var jobs = mock(EventBookingVendorRepository.class);
        var vendors = mock(PartnerVendorRepository.class);
        var service = new EventBookingVendorService(jobs, vendors, mock(EventBookingRepository.class), mock(PartnerVendorService.class),
                mock(VendorAssignmentNotifier.class), mock(ServiceListingRepository.class), mock(VendorRewardService.class),
                mock(VendorJobLinkService.class), mock(CookHomeJobs.class), mock(VendorCommission.class));
        PartnerVendor asha = PartnerVendor.builder().id(UUID.randomUUID()).businessName("Asha").phone("9811111111").build();
        UUID one = UUID.randomUUID(), two = UUID.randomUUID(), gone = UUID.randomUUID();
        when(jobs.findByStatusNot(VendorAssignmentStatus.CANCELLED)).thenReturn(List.of(job(one, asha.getId()), job(two, asha.getId()), job(gone, UUID.randomUUID())));
        when(vendors.findAllById(any())).thenReturn(List.of(asha));

        var all = service.allActive();
        assertThat(all).extracting(a -> a.eventBookingId()).containsExactly(one, two, gone);
        assertThat(all).extracting(a -> a.vendorBusinessName()).containsExactly("Asha", "Asha", null);
        verify(vendors, never()).findById(any());
    }

    private static EventBookingVendor job(UUID booking, UUID vendor) {
        return EventBookingVendor.builder().id(UUID.randomUUID()).eventBookingId(booking).vendorId(vendor)
                .status(VendorAssignmentStatus.ASSIGNED).build();
    }
}
