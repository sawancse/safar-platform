package com.safar.hotels.entity;

import com.safar.hotels.supplier.HotelSupplier;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "hotel_bookings", schema = "hotels")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class HotelBooking {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, unique = true, length = 20)
    private String bookingRef;

    @Column(nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private HotelSupplier supplier;

    @Column(nullable = false)
    private String supplierHotelId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String supplierOfferId;

    private String supplierPrebookId;
    private String supplierBookingId;
    private String hotelConfirmationCode;

    private String hotelName;
    private String city;
    private String roomName;
    private String boardName;

    @Column(nullable = false)
    private LocalDate checkin;

    @Column(nullable = false)
    private LocalDate checkout;

    @Builder.Default
    private int rooms = 1;
    @Builder.Default
    private int adults = 1;
    @Builder.Default
    private int children = 0;

    private Boolean refundable;

    @Column(columnDefinition = "TEXT")
    private String cancellationPolicyJson;

    @Column(columnDefinition = "TEXT")
    private String holderJson;

    @Column(columnDefinition = "TEXT")
    private String guestsJson;

    @Builder.Default
    @Column(nullable = false, length = 3)
    private String currency = "INR";

    /** What the supplier charges us. */
    @Column(nullable = false)
    private Long netAmountPaise;

    /** sell − net. */
    @Column(nullable = false)
    private Long markupPaise;

    /** What the guest pays us via Razorpay. */
    @Column(nullable = false)
    private Long sellAmountPaise;

    /** Taxes/fees the guest pays at the property (informational, not charged by us). */
    @Builder.Default
    @Column(nullable = false)
    private Long payAtHotelPaise = 0L;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private HotelBookingStatus status;

    private Instant priceExpiresAt;

    private String razorpayOrderId;
    private String razorpayPaymentId;
    private String refundId;
    private Long refundAmountPaise;
    /** Owed to the guest after a cancellation; set before the refund call so a failure can be retried. */
    private Long refundDuePaise;
    private Long supplierCancelFeePaise;

    @Column(columnDefinition = "TEXT")
    private String failureReason;

    private Instant confirmedAt;
    private Instant cancelledAt;

    /** Optimistic lock: two confirm-payment calls at once can't both book at the supplier. */
    @Version
    private Long version;

    @CreationTimestamp
    private Instant createdAt;

    @UpdateTimestamp
    private Instant updatedAt;
}
