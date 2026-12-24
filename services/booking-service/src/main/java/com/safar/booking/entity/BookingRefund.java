package com.safar.booking.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Money going back to the guest because a paid stay was cancelled (V57). */
@Entity
@Table(name = "booking_refunds", schema = "bookings")
@Data
public class BookingRefund {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "booking_id", nullable = false, unique = true)
    private UUID bookingId;

    @Column(name = "refund_percent", nullable = false)
    private int refundPercent;

    /** Why this percentage, in words. */
    @Column(nullable = false, length = 200)
    private String rule;

    @Column(name = "refunded_paise")
    private Long refundedPaise;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "requested_at", nullable = false)
    private OffsetDateTime requestedAt;

    @Column(name = "processed_at")
    private OffsetDateTime processedAt;

    @Column(length = 500)
    private String error;
}
