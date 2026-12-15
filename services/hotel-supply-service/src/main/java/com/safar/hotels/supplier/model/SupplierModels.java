package com.safar.hotels.supplier.model;

import java.time.LocalDate;
import java.util.List;

/**
 * Supplier-neutral records exchanged between {@code HotelSupplyAdapter}s and the services.
 * Every amount is in paise (INR). Adapters convert from the supplier's own format.
 */
public final class SupplierModels {

    private SupplierModels() {}

    public record Occupancy(int adults, List<Integer> childrenAges) {
        public Occupancy {
            childrenAges = childrenAges == null ? List.of() : List.copyOf(childrenAges);
        }
    }

    /**
     * Either city (+ countryCode), lat/lng (+ radius), hotelIds or hotelName must be set.
     * {@code hotelName} is a partial, case-insensitive name; with a city it only matches there.
     */
    public record HotelSearchQuery(
            String hotelName,
            String city,
            String countryCode,
            Double latitude,
            Double longitude,
            Integer radiusMeters,
            /** Supplier place id: search everywhere inside it (a whole state). */
            String placeId,
            /** Keep only hotels whose PIN code starts with one of these (empty = no filter). */
            List<String> pinPrefixes,
            List<String> hotelIds,
            LocalDate checkin,
            LocalDate checkout,
            List<Occupancy> occupancies,
            List<Integer> stars,
            int limit,
            String currency,
            String guestNationality) {}

    /**
     * AREA = a locality, neighbourhood, airport or station ("Gachibowli"). LANDMARK = a street,
     * building or point of interest, which can also be a hotel's name ("Novotel Hotel Road").
     * STATE = a state or district ("Goa", "Kerala", "North Goa"): too big for a city search.
     */
    public enum PlaceKind { AREA, LANDMARK, CITY, STATE, HOTEL, OTHER }

    /**
     * A place the search text resolved to. {@code name} is its own name ("Gachibowli"),
     * {@code city} the city it lies in ("Hyderabad"; for a CITY, the city itself; null for a STATE).
     * {@code placeId} is the supplier's id for it, used to search a whole state; {@code state} the
     * state it lies in ("Kerala"; for a state, itself).
     */
    public record PlaceMatch(PlaceKind kind, String name, String city, double latitude, double longitude,
                             String placeId, String state) {}

    public record HotelSummary(
            String id, String name, String address, String city,
            Double stars, Double rating, Integer reviewCount,
            Double latitude, Double longitude, String photoUrl) {}

    /** A penalty that applies from {@code from} (supplier's time string) onwards. */
    public record CancelPenalty(String from, long amountPaise) {}

    /** One bookable room offer at net price. */
    public record SupplierOffer(
            String supplierOfferId,
            String roomName,
            String boardName,
            boolean refundable,
            long netPaise,
            long suggestedSellingPaise,
            long payAtHotelPaise,
            List<CancelPenalty> cancelPenalties) {}

    public record SupplierHotelRates(String supplierHotelId, HotelSummary hotel, List<SupplierOffer> offers) {}

    public record SupplierHotelContent(
            String id, String name, String description, String address, String city,
            Double stars, Double rating, Double latitude, Double longitude,
            List<String> photos, List<String> facilities,
            String checkinTime, String checkoutTime, String importantInfo) {}

    public record PrebookResult(
            String prebookId,
            String supplierOfferId,
            String supplierHotelId,
            LocalDate checkin,
            LocalDate checkout,
            int rooms,
            int adults,
            int children,
            long netPaise,
            long suggestedSellingPaise,
            long payAtHotelPaise,
            boolean priceChanged,
            boolean cancellationChanged,
            boolean boardChanged,
            String roomName,
            String boardName,
            Boolean refundable,
            List<CancelPenalty> cancelPenalties) {}

    public record Guest(String firstName, String lastName, String email, String phone) {}

    public record RoomGuest(int occupancyNumber, String firstName, String lastName, String email) {}

    public record SupplierBookRequest(String prebookId, String clientReference, Guest holder, List<RoomGuest> guests) {}

    public record SupplierBookingResult(String supplierBookingId, String status, String hotelConfirmationCode, long chargedPaise) {}

    public record SupplierCancelResult(boolean cancelled, String status, long cancellationFeePaise, long supplierRefundPaise) {}
}
