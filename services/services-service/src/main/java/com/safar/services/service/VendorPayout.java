package com.safar.services.service;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.EventBookingVendorRepository;
import lombok.extern.slf4j.Slf4j;

/** What a vendor is paid for a booking: the booking's price without BhramanKaro's commission. */
@Slf4j
final class VendorPayout {

    private VendorPayout() {}

    /** The payout when nobody entered another amount. */
    static long defaultFor(EventBooking b) {
        if (b.getChefEarningsPaise() != null) return b.getChefEarningsPaise();
        long total = b.getTotalAmountPaise() == null ? 0 : b.getTotalAmountPaise();
        return Math.max(0, total - (b.getPlatformFeePaise() == null ? 0 : b.getPlatformFeePaise()));
    }

    /**
     * The booking's price changed: bring the unpaid payout along. An amount an admin agreed with the
     * vendor is left alone, unless {@code moveAgreed}: then it moves by the same difference.
     */
    static void priceChanged(EventBookingVendorRepository repo, EventBooking b, long before, boolean moveAgreed) {
        long now = defaultFor(b);
        for (EventBookingVendor v : repo.findByEventBookingIdOrderByCreatedAtDesc(b.getId())) {
            if (v.getStatus() == VendorAssignmentStatus.CANCELLED) continue;
            Long payout = v.getPayoutPaise();
            if ("PAID".equals(v.getPayoutStatus())) {
                if (before != now) log.warn("{}: price changed after the vendor was paid; payout stays {} paise", b.getBookingRef(), payout);
                continue;
            }
            if (payout == null || payout == before) v.setPayoutPaise(now);
            else if (moveAgreed) v.setPayoutPaise(Math.max(0, payout + now - before));
            else continue;
            repo.save(v);
        }
    }
}
