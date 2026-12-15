package com.safar.hotels.controller;

import com.safar.hotels.dto.HotelDtos.*;
import com.safar.hotels.service.HotelBookingService;
import com.safar.hotels.service.HotelSearchService;
import com.safar.hotels.supplier.HotelSupplier;
import com.safar.hotels.supplier.model.SupplierModels.SupplierHotelContent;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hotels")
@RequiredArgsConstructor
public class HotelController {

    private final HotelSearchService searchService;
    private final HotelBookingService bookingService;

    /**
     * Public search. Give {@code city}, or {@code lat}+{@code lng}, or {@code supplier}+{@code hotelId}
     * (rates for one hotel). Prices are for the whole stay, all rooms, in paise.
     */
    @GetMapping("/search")
    public HotelSearchResponse search(
            @RequestParam(required = false) String city,
            @RequestParam(required = false) String hotelName,
            @RequestParam(required = false, defaultValue = "IN") String country,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lng,
            @RequestParam(required = false) Integer radius,
            @RequestParam(required = false) String supplier,
            @RequestParam(required = false) String hotelId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkin,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkout,
            @RequestParam(defaultValue = "1") int rooms,
            @RequestParam(defaultValue = "2") int adults,
            @RequestParam(required = false) List<Integer> childrenAges,
            @RequestParam(required = false) List<Integer> stars) {
        HotelSupplier s = parseSupplier(supplier);
        if (hotelId != null && s == null) throw new IllegalArgumentException("supplier is required with hotelId");
        return searchService.search(new HotelSearchService.SearchParams(
                hotelName, city, country, lat, lng, radius, s, hotelId,
                checkin, checkout, rooms, adults, childrenAges, stars));
    }

    @GetMapping("/content/{supplier}/{hotelId}")
    public SupplierHotelContent content(@PathVariable String supplier, @PathVariable String hotelId) {
        return searchService.content(parseSupplier(supplier), hotelId);
    }

    @PostMapping("/prebook")
    public HotelBookingView prebook(Authentication auth, @Valid @RequestBody PrebookRequest req) {
        return bookingService.prebook(userId(auth), req);
    }

    @PostMapping("/bookings/{id}/payment-order")
    public PaymentOrderResponse paymentOrder(Authentication auth, @PathVariable UUID id,
                                             @Valid @RequestBody PaymentOrderRequest req) {
        return bookingService.createPaymentOrder(userId(auth), id, req);
    }

    @PostMapping("/bookings/{id}/confirm-payment")
    public HotelBookingView confirmPayment(Authentication auth, @PathVariable UUID id,
                                           @RequestBody(required = false) ConfirmPaymentRequest req) {
        return bookingService.confirmPayment(userId(auth), id, req);
    }

    /**
     * Ask Razorpay whether this booking's open order was paid. The checkout page calls it on
     * load and when the tab becomes visible again: on phones, paying by UPI switches to the
     * UPI app and the page's payment callback is often lost.
     */
    @PostMapping("/bookings/{id}/check-payment")
    public HotelBookingView checkPayment(Authentication auth, @PathVariable UUID id) {
        return bookingService.checkPayment(userId(auth), id);
    }

    @PostMapping("/bookings/{id}/cancel")
    public HotelBookingView cancel(Authentication auth, @PathVariable UUID id) {
        return bookingService.cancel(userId(auth), id);
    }

    @GetMapping("/bookings/my")
    public Page<HotelBookingView> my(Authentication auth,
                                     @RequestParam(defaultValue = "0") int page,
                                     @RequestParam(defaultValue = "20") int size) {
        return bookingService.mine(userId(auth), PageRequest.of(page, Math.min(size, 50)));
    }

    @GetMapping("/bookings/{id}")
    public HotelBookingView get(Authentication auth, @PathVariable UUID id) {
        return bookingService.get(userId(auth), id);
    }

    static UUID userId(Authentication auth) {
        if (auth == null || auth.getName() == null) throw new org.springframework.security.access.AccessDeniedException("Login required");
        try {
            return UUID.fromString(auth.getName());
        } catch (IllegalArgumentException e) {
            throw new org.springframework.security.access.AccessDeniedException("Invalid user");
        }
    }

    static HotelSupplier parseSupplier(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return HotelSupplier.valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown hotel supplier: " + s);
        }
    }
}
