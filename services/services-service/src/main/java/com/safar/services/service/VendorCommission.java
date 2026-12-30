package com.safar.services.service;

import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.ServiceListing;
import com.safar.services.repository.ChefBookingRepository;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.ServiceListingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * A booking from a fixed-price page is made before anyone knows who does the job. When a vendor with an
 * own commission rate gets it, our part and the vendor's part change; the customer's price never does.
 */
@Service
@RequiredArgsConstructor
public class VendorCommission {

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final CommissionRules rules;
    private final ServiceListingRepository listings;
    private final EventBookingRepository events;
    private final ChefBookingRepository homeBookings;

    /** Call before the payout is worked out. {@code b} may be the read-only copy of a cook-at-home booking. */
    @Transactional
    public void given(EventBooking b, PartnerVendor vendor) {
        change(b, rules.vendorRate(vendor.getId()).orElseGet(() -> vendor.getServiceListingId() == null ? null
                : listings.findById(vendor.getServiceListingId()).map(ServiceListing::getCommissionPctOverride).orElse(null)));
    }

    /** The vendor is off the job: back to the booking's normal rate. */
    @Transactional
    public void takenBack(UUID bookingId) {
        events.findById(bookingId).or(() -> homeBookings.findById(bookingId).map(CookHomeJobs::asEvent)).ifPresent(b -> change(b, null));
    }

    private void change(EventBooking b, BigDecimal own) {
        Long total = b.getTotalAmountPaise(), fee = b.getPlatformFeePaise();
        if (total == null || total <= 0 || fee == null) return;
        BigDecimal standard = b.getStandardCommissionPct();
        if (own == null && standard == null) return;
        if (standard == null) {
            standard = BigDecimal.valueOf(fee).multiply(HUNDRED).divide(BigDecimal.valueOf(total), 6, RoundingMode.HALF_UP);
        }
        long newFee = BigDecimal.valueOf(total).multiply(own == null ? standard : own).divide(HUNDRED, 0, RoundingMode.HALF_UP).longValueExact();
        long earnings = VendorPayout.defaultFor(b) + fee - newFee;
        b.setPlatformFeePaise(newFee);
        b.setChefEarningsPaise(earnings);
        b.setStandardCommissionPct(own == null ? null : standard);

        ChefBooking home = homeBookings.findById(b.getId()).orElse(null);
        if (home == null) {
            events.save(b);
            return;
        }
        home.setPlatformFeePaise(newFee);
        home.setChefEarningsPaise(earnings);
        home.setStandardCommissionPct(b.getStandardCommissionPct());
        homeBookings.save(home);
    }
}
