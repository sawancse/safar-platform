package com.safar.hotels.dto;

import com.safar.hotels.supplier.model.SupplierModels.CancelPenalty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Request/response records for the public and user hotel API. Prices are for the whole stay, all rooms. */
public final class HotelDtos {

    private HotelDtos() {}

    // ── search ──────────────────────────────────────────────────────────────

    public record RoomOffer(
            String offerId,              // "LITEAPI:<supplier offer id>" — send back to /prebook
            String roomName,
            String boardName,
            boolean refundable,
            long pricePaise,
            long payAtHotelPaise,
            List<CancelPenalty> cancelPenalties) {}

    public record HotelResult(
            String supplier,
            String hotelId,
            String name,
            String address,
            String city,
            Double stars,
            Double rating,
            Integer reviewCount,
            Double latitude,
            Double longitude,
            String photoUrl,
            long fromPricePaise,
            List<RoomOffer> offers) {}

    public record HotelSearchResponse(
            List<HotelResult> hotels,
            int count,
            int nights,
            List<String> suppliers,
            List<String> supplierErrors,
            /** The hotel name that was matched, or null for a plain city/area search. */
            String hotelName,
            /** The city the search was limited to, or null when it ran across the whole country. */
            String city,
            /** Area or landmark searched around ("Gachibowli, Hyderabad"), or null. */
            String area,
            /** State or district searched as a whole ("Goa", "Kerala"), or null. */
            String region) {}

    // ── prebook / pay ───────────────────────────────────────────────────────

    public record PrebookRequest(
            @NotBlank(message = "offerId is required") String offerId,
            @NotNull(message = "checkin is required") LocalDate checkin,
            @NotNull(message = "checkout is required") LocalDate checkout,
            @Min(value = 1, message = "rooms must be at least 1") Integer rooms,
            @Min(value = 1, message = "adults must be at least 1") Integer adults,
            List<Integer> childrenAges,
            String hotelName,
            String city) {}

    public record GuestInput(
            @NotBlank(message = "first name is required") String firstName,
            @NotBlank(message = "last name is required") String lastName,
            @Email(message = "email is invalid") String email,
            String phone) {}

    public record PaymentOrderRequest(
            @NotNull(message = "holder is required") @Valid GuestInput holder,
            @Valid List<GuestInput> roomGuests) {}

    public record ConfirmPaymentRequest(
            String razorpayOrderId,
            String razorpayPaymentId,
            String razorpaySignature) {}

    public record PaymentOrderResponse(
            UUID bookingId,
            String bookingRef,
            String razorpayOrderId,
            String razorpayKeyId,
            long amountPaise,
            String currency,
            boolean sandbox) {}

    /** What a guest sees. Net price and our markup are never exposed here. */
    public record HotelBookingView(
            UUID id,
            String bookingRef,
            String status,
            String supplier,
            String hotelId,
            String hotelName,
            String city,
            String roomName,
            String boardName,
            LocalDate checkin,
            LocalDate checkout,
            int rooms,
            int adults,
            int children,
            Boolean refundable,
            List<CancelPenalty> cancelPenalties,
            long pricePaise,
            long payAtHotelPaise,
            String currency,
            Instant priceExpiresAt,
            boolean priceChanged,
            boolean cancellationChanged,
            boolean boardChanged,
            String hotelConfirmationCode,
            Long refundAmountPaise,
            String failureReason,
            Instant createdAt) {}
}
