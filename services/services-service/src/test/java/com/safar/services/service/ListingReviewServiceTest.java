package com.safar.services.service;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.enums.ServiceListingStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.ServiceListingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ListingReviewServiceTest {

    @Mock ServiceListingRepository listingRepo;
    @Mock EventBookingRepository eventRepo;
    @InjectMocks ListingReviewService svc;

    private ServiceListing listing(String type, Double avg, Integer count) {
        ServiceListing l = new ServiceListing();
        l.setId(UUID.randomUUID());
        l.setServiceType(type);
        l.setBusinessName("Biz " + type);
        if (avg != null) l.setAvgRating(BigDecimal.valueOf(avg));
        l.setRatingCount(count);
        return l;
    }

    private EventBooking review(int stars) {
        EventBooking e = new EventBooking();
        e.setId(UUID.randomUUID());
        e.setRatingGiven(stars);
        e.setCustomerName("Asha Kumari");
        return e;
    }

    @Test
    void ratingsByType_weightsByReviewCount() {
        when(listingRepo.findByStatus(ServiceListingStatus.VERIFIED)).thenReturn(List.of(
                listing("PANDIT", 5.0, 1), listing("PANDIT", 4.0, 3), listing("PANDIT", null, 0),
                listing("CAKE_DESIGNER", null, 0)));
        var out = svc.ratingsByType();
        var pandit = out.stream().filter(t -> t.serviceType().equals("PANDIT")).findFirst().orElseThrow();
        assertThat(pandit.avgRating()).isEqualByComparingTo("4.3");   // (5 + 12) / 4 = 4.25
        assertThat(pandit.reviewCount()).isEqualTo(4);
        assertThat(pandit.vendorCount()).isEqualTo(3);
        var cake = out.stream().filter(t -> t.serviceType().equals("CAKE_DESIGNER")).findFirst().orElseThrow();
        assertThat(cake.avgRating()).isNull();
    }

    @Test
    void reply_onlyOnOwnListings_andBlankRemoves() {
        UUID vendor = UUID.randomUUID();
        ServiceListing mine = listing("PANDIT", 5.0, 1);
        EventBooking r = review(5);
        when(listingRepo.findByVendorUserId(vendor)).thenReturn(List.of(mine));
        when(eventRepo.findReviewsForListing(mine.getId())).thenReturn(List.of(r));
        when(eventRepo.save(any())).thenAnswer(i -> i.getArgument(0));

        var res = svc.reply(vendor, r.getId(), "  Thank you!  ");
        assertThat(res.vendorReply()).isEqualTo("Thank you!");
        assertThat(res.reviewerName()).isEqualTo("Asha K.");

        assertThat(svc.reply(vendor, r.getId(), " ").vendorReply()).isNull();
        assertThat(r.getVendorRepliedAt()).isNull();

        assertThatThrownBy(() -> svc.reply(vendor, UUID.randomUUID(), "hi"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> svc.reply(vendor, r.getId(), "x".repeat(1001)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
