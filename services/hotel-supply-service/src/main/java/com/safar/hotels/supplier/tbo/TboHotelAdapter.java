package com.safar.hotels.supplier.tbo;

import com.safar.hotels.config.HotelsProperties;
import com.safar.hotels.supplier.HotelSupplier;
import com.safar.hotels.supplier.HotelSupplierException;
import com.safar.hotels.supplier.HotelSupplyAdapter;
import com.safar.hotels.supplier.model.SupplierModels.*;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * TBO Holidays hotel API — placeholder so TBO plugs in without touching anything else.
 *
 * To go live: implement the six methods against TBO's Hotel API (search → room details →
 * block room → book → cancel), set {@link #IMPLEMENTED} to true, and set
 * TBO_HOTEL_ENABLED=true plus TBO_HOTEL_USERNAME / TBO_HOTEL_PASSWORD / TBO_HOTEL_BASE_URL.
 * Until then it always reports inactive, even if the flag is on, so it can never take a booking.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class TboHotelAdapter implements HotelSupplyAdapter {

    static final boolean IMPLEMENTED = false;

    private final HotelsProperties props;

    @PostConstruct
    void warnIfFlaggedOn() {
        if (props.getTbo().isEnabled() && !IMPLEMENTED) {
            log.warn("TBO_HOTEL_ENABLED=true but the TBO hotel adapter is not implemented yet; it stays off.");
        }
    }

    @Override
    public HotelSupplier supplier() {
        return HotelSupplier.TBO;
    }

    @Override
    public boolean isActive() {
        return inactiveReason() == null;
    }

    @Override
    public String inactiveReason() {
        HotelsProperties.Tbo c = props.getTbo();
        if (!c.isEnabled()) return "TBO_HOTEL_ENABLED=false";
        if (blank(c.getUsername()) || blank(c.getPassword()) || blank(c.getBaseUrl())) return "TBO credentials not set";
        if (!IMPLEMENTED) return "adapter not implemented yet";
        return null;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private HotelSupplierException notReady() {
        return new HotelSupplierException("TBO hotel adapter is not available: " + inactiveReason());
    }

    @Override public List<SupplierHotelRates> search(HotelSearchQuery query) { throw notReady(); }
    @Override public SupplierHotelContent content(String supplierHotelId) { throw notReady(); }
    @Override public PrebookResult prebook(String supplierOfferId) { throw notReady(); }
    @Override public SupplierBookingResult book(SupplierBookRequest request) { throw notReady(); }
    @Override public SupplierCancelResult cancel(String supplierBookingId) { throw notReady(); }
    @Override public Optional<SupplierBookingResult> findBooking(String clientReference) { throw notReady(); }
    @Override public Optional<SupplierBookingResult> getBooking(String supplierBookingId) { throw notReady(); }
}
