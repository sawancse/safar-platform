package com.safar.booking.service;

import com.safar.booking.entity.Coupon;
import com.safar.booking.repository.BookingRepository;
import com.safar.booking.repository.CouponRedemptionRepository;
import com.safar.booking.repository.CouponRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CouponFirstStayTest {

    @Mock CouponRepository couponRepo;
    @Mock CouponRedemptionRepository redemptionRepo;
    @Mock ListingServiceClient listingClient;
    @Mock BookingRepository bookingRepo;
    @InjectMocks CouponService service;

    UUID user = UUID.randomUUID();
    UUID listing = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        Coupon welcome = Coupon.builder().id(UUID.randomUUID()).code("WELCOME10").scope("PLATFORM")
                .discountType("PERCENT").percentOff(10).maxDiscountPaise(100_000L)
                .perUserLimit(1).firstBookingOnly(true).active(true).build();
        lenient().when(couponRepo.findByCodeIgnoreCase("WELCOME10")).thenReturn(Optional.of(welcome));
    }

    @Test
    void firstTimeGuestGetsTenPercentCappedAtThousand() {
        when(bookingRepo.existsByGuestIdAndStatusIn(eq(user), any())).thenReturn(false);
        // ₹5,000 stay -> ₹500 off
        assertThat(service.validate("WELCOME10", listing, user, 500_000L).discountPaise()).isEqualTo(50_000L);
        // ₹50,000 stay -> 10% would be ₹5,000, capped at ₹1,000
        assertThat(service.validate("WELCOME10", listing, user, 5_000_000L).discountPaise()).isEqualTo(100_000L);
    }

    @Test
    void returningGuestIsRejected() {
        when(bookingRepo.existsByGuestIdAndStatusIn(eq(user), any())).thenReturn(true);
        var r = service.validate("WELCOME10", listing, user, 500_000L);
        assertThat(r.valid()).isFalse();
        assertThat(r.message()).contains("first stay");
    }

    @Test
    void anonymousMustLogIn() {
        var r = service.validate("WELCOME10", listing, null, 500_000L);
        assertThat(r.valid()).isFalse();
        verifyNoInteractions(bookingRepo);
    }
}
