package com.safar.hotels.entity;

/** See docs/architecture-hotel-supply-liteapi.md §6. */
public enum HotelBookingStatus {
    PRICE_CHECKED,      // prebooked, price locked until priceExpiresAt
    PAYMENT_PENDING,    // Razorpay order created
    PAID,               // signature verified; supplier booking in progress
    CONFIRMED,          // supplier confirmed
    FAILED,             // supplier booking failed after payment; refund pending/failed
    REFUNDED,           // money returned after FAILED
    CANCELLED,          // cancelled after CONFIRMED (refund issued per policy)
    EXPIRED             // price lock lapsed before payment
}
