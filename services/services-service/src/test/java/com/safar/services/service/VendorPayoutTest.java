package com.safar.services.service;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.EventBookingVendorRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VendorPayoutTest {

    private final EventBookingVendorRepository repo = mock(EventBookingVendorRepository.class);

    /** DR-5HM9CD8Z: quoted ₹500, final bill ₹1,100 with tolls, commission ₹50. */
    private final EventBooking b = EventBooking.builder().id(UUID.randomUUID())
            .totalAmountPaise(110_000L).platformFeePaise(5_000L).chefEarningsPaise(105_000L).build();

    private Long after(Long payout, String payoutStatus, VendorAssignmentStatus status, boolean moveAgreed) {
        EventBookingVendor v = EventBookingVendor.builder().payoutPaise(payout).payoutStatus(payoutStatus).status(status).build();
        when(repo.findByEventBookingIdOrderByCreatedAtDesc(b.getId())).thenReturn(List.of(v));
        VendorPayout.priceChanged(repo, b, 45_000L, moveAgreed);
        return v.getPayoutPaise();
    }

    @Test
    void theDefaultLeavesOutTheCommission() {
        assertThat(VendorPayout.defaultFor(b)).isEqualTo(105_000L);
        assertThat(VendorPayout.defaultFor(EventBooking.builder().totalAmountPaise(1_000L).platformFeePaise(150L).build())).isEqualTo(850L);
        assertThat(VendorPayout.defaultFor(EventBooking.builder().build())).isZero();
    }

    @Test
    void anUnpaidPayoutFollowsThePrice_butNotAnAgreedPaidOrCancelledOne() {
        VendorAssignmentStatus on = VendorAssignmentStatus.CONFIRMED;
        assertThat(after(45_000L, "PENDING", on, true)).isEqualTo(105_000L);
        assertThat(after(null, "PENDING", on, false)).isEqualTo(105_000L);
        assertThat(after(40_000L, "PENDING", on, true)).isEqualTo(100_000L);    // agreed amount + the extra ₹600
        assertThat(after(40_000L, "PENDING", on, false)).isEqualTo(40_000L);
        assertThat(after(45_000L, "PAID", on, true)).isEqualTo(45_000L);
        assertThat(after(45_000L, "PENDING", VendorAssignmentStatus.CANCELLED, true)).isEqualTo(45_000L);
    }
}
