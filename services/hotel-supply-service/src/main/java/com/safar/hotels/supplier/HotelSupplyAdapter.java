package com.safar.hotels.supplier;

import com.safar.hotels.supplier.model.SupplierModels.*;

import java.util.List;
import java.util.Optional;

/**
 * One wholesale hotel supplier (LiteAPI, TBO, ...). Implementations are Spring beans; the
 * {@link HotelSupplierRegistry} picks them up automatically. Turning a supplier on or off is
 * config only — see docs/architecture-hotel-supply-liteapi.md §2.
 *
 * All amounts returned are NET (what we pay the supplier), in paise. Markup is added by
 * {@code MarkupService}, never by the adapter.
 */
public interface HotelSupplyAdapter {

    HotelSupplier supplier();

    /** Enabled flag on, credentials present, and the adapter is implemented. */
    boolean isActive();

    /** Human-readable reason when {@link #isActive()} is false (shown in admin). */
    default String inactiveReason() {
        return isActive() ? null : "disabled";
    }

    List<SupplierHotelRates> search(HotelSearchQuery query);

    /**
     * What free text in the search box names: an area/landmark (search around its coordinates),
     * a city, or a hotel. Empty when this supplier has no place lookup or nothing matched.
     */
    default Optional<PlaceMatch> resolvePlace(String text, String countryCode) {
        return Optional.empty();
    }

    SupplierHotelContent content(String supplierHotelId);

    /** Lock the rate for an offer. Must be called before taking payment. */
    PrebookResult prebook(String supplierOfferId);

    /** Book a prebooked rate. Must be idempotent on {@code clientReference}. */
    SupplierBookingResult book(SupplierBookRequest request);

    SupplierCancelResult cancel(String supplierBookingId);

    /** Look up a booking by our booking id (the clientReference we sent). Empty if the supplier has none. */
    Optional<SupplierBookingResult> findBooking(String clientReference);

    /** Current state of a supplier booking (e.g. to check whether a cancel went through). */
    Optional<SupplierBookingResult> getBooking(String supplierBookingId);
}
