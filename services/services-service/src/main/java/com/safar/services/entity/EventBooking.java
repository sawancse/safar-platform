package com.safar.services.entity;

import com.safar.services.entity.enums.EventBookingStatus;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "event_bookings", schema = "chefs")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EventBooking {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "booking_ref", unique = true, length = 20)
    private String bookingRef;

    @Column(name = "chef_id")
    private UUID chefId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "chef_name")
    private String chefName;

    @Column(name = "customer_name")
    private String customerName;

    @Column(name = "customer_phone")
    private String customerPhone;

    @Column(name = "customer_email")
    private String customerEmail;

    @Column(name = "event_type")
    private String eventType;

    @Column(name = "event_date")
    private LocalDate eventDate;

    @Column(name = "event_time")
    private String eventTime;

    @Column(name = "duration_hours")
    @Builder.Default
    private Integer durationHours = 4;

    @Column(name = "guest_count")
    private Integer guestCount;

    @Column(name = "venue_address", columnDefinition = "TEXT")
    private String venueAddress;

    private String city;

    private String locality;

    private String pincode;

    @Column(name = "menu_package_id")
    private UUID menuPackageId;

    /** Set when the customer booked a specific vendor storefront (V34); null = platform-managed. */
    @Column(name = "service_listing_id")
    private UUID serviceListingId;

    @Column(name = "menu_description", columnDefinition = "TEXT")
    private String menuDescription;

    @Column(name = "cuisine_preferences")
    private String cuisinePreferences;

    @Column(name = "price_per_plate_paise")
    private Long pricePerPlatePaise;

    @Column(name = "total_food_paise")
    private Long totalFoodPaise;

    @Column(name = "decoration_paise")
    @Builder.Default
    private Long decorationPaise = 0L;

    @Column(name = "cake_paise")
    @Builder.Default
    private Long cakePaise = 0L;

    @Column(name = "staff_paise")
    @Builder.Default
    private Long staffPaise = 0L;

    @Column(name = "other_addons_paise")
    @Builder.Default
    private Long otherAddonsPaise = 0L;

    @Column(name = "total_amount_paise")
    private Long totalAmountPaise;

    @Column(name = "advance_amount_paise")
    private Long advanceAmountPaise;

    @Column(name = "balance_amount_paise")
    private Long balanceAmountPaise;

    @Column(name = "platform_fee_paise")
    private Long platformFeePaise;

    /** Set while a vendor with an own commission rate has the job: the rate to go back to. */
    @Column(name = "standard_commission_pct", precision = 9, scale = 6)
    private java.math.BigDecimal standardCommissionPct;

    @Column(name = "chef_earnings_paise")
    private Long chefEarningsPaise;

    @Column(name = "addons_json", columnDefinition = "TEXT")
    private String addonsJson;

    @Column(name = "services_json", columnDefinition = "TEXT")
    private String servicesJson;

    @Column(name = "staff_roles_json", columnDefinition = "TEXT")
    private String staffRolesJson;

    @Column(name = "special_requests", columnDefinition = "TEXT")
    private String specialRequests;

    // ── V31: pandit-specific structured fields (promoted out of menu_description JSON) ──
    @Column(name = "pandit_count")
    @Builder.Default
    private Integer panditCount = 1;

    @Column(name = "samagri_tier", length = 20)
    private String samagriTier;             // BASIC | STANDARD | PREMIUM

    @Enumerated(EnumType.STRING)
    private EventBookingStatus status;

    @Column(name = "quoted_at")
    private OffsetDateTime quotedAt;

    @Column(name = "confirmed_at")
    private OffsetDateTime confirmedAt;

    @Column(name = "completed_at")
    private OffsetDateTime completedAt;

    @Column(name = "cancelled_at")
    private OffsetDateTime cancelledAt;

    @Column(name = "cancellation_reason")
    private String cancellationReason;

    @Column(name = "rating_given")
    private Integer ratingGiven;

    @Column(name = "review_comment", columnDefinition = "TEXT")
    private String reviewComment;

    /** Photos / videos attached to the review, comma-separated (V48). */
    @Column(name = "review_photo_urls", columnDefinition = "TEXT")
    private String reviewPhotoUrls;

    @Column(name = "review_video_urls", columnDefinition = "TEXT")
    private String reviewVideoUrls;

    /** Optional aspect stars (1-5) given with the review (V45). */
    @Column(name = "rating_quality")
    private Integer ratingQuality;

    @Column(name = "rating_punctuality")
    private Integer ratingPunctuality;

    @Column(name = "rating_value")
    private Integer ratingValue;

    @Column(name = "reviewed_at")
    private java.time.OffsetDateTime reviewedAt;

    /** The vendor's public reply to the review (V45). */
    @Column(name = "vendor_reply", columnDefinition = "TEXT")
    private String vendorReply;

    @Column(name = "vendor_replied_at")
    private java.time.OffsetDateTime vendorRepliedAt;

    @Column(name = "reminder_sent")
    @Builder.Default
    private Boolean reminderSent = false;

    @Column(name = "invoice_number", length = 30)
    private String invoiceNumber;

    @Column(name = "modified_at")
    private OffsetDateTime modifiedAt;

    @Column(name = "modification_count")
    @Builder.Default
    private Integer modificationCount = 0;

    @Column(name = "start_job_otp", length = 6)
    private String startJobOtp;

    @Column(name = "job_started_at")
    private OffsetDateTime jobStartedAt;

    @Column(name = "balance_paid_at")
    private OffsetDateTime balancePaidAt;

    // ── V30 Razorpay handles (audit trail + lets payBalance verify caller paid) ──
    @Column(name = "advance_razorpay_order_id", length = 64)
    private String advanceRazorpayOrderId;

    @Column(name = "advance_razorpay_payment_id", length = 64)
    private String advanceRazorpayPaymentId;

    @Column(name = "balance_razorpay_order_id", length = 64)
    private String balanceRazorpayOrderId;

    @Column(name = "balance_razorpay_payment_id", length = 64)
    private String balanceRazorpayPaymentId;

    // ── V58 paid in cash, recorded by an admin ──
    @Column(name = "advance_cash_at")
    private OffsetDateTime advanceCashAt;

    @Column(name = "balance_cash_at")
    private OffsetDateTime balanceCashAt;

    @Column(name = "cash_recorded_by")
    @com.fasterxml.jackson.annotation.JsonIgnore
    private UUID cashRecordedBy;

    @Column(name = "cash_note", length = 300)
    private String cashNote;

    // ── V40 refundable deposit (appliance rentals) — see DepositService ──
    /** Deposit charged with the advance (included in advanceAmountPaise, not in totalAmountPaise). */
    @Column(name = "deposit_paise")
    private Long depositPaise;

    /** UNPAID | HELD | REFUND_REQUESTED | REFUNDED | REFUND_FAILED | KEPT | VOID */
    @Column(name = "deposit_status", length = 20)
    private String depositStatus;

    @Column(name = "deposit_kept_paise")
    private Long depositKeptPaise;

    @Column(name = "deposit_kept_reason", length = 500)
    private String depositKeptReason;

    @Column(name = "deposit_photo_url", columnDefinition = "TEXT")
    private String depositPhotoUrl;

    @Column(name = "deposit_returned_at")
    private OffsetDateTime depositReturnedAt;

    @Column(name = "deposit_refund_paise")
    private Long depositRefundPaise;

    @Column(name = "deposit_refund_requested_at")
    private OffsetDateTime depositRefundRequestedAt;

    @Column(name = "deposit_refund_attempts")
    private Integer depositRefundAttempts;

    @Column(name = "deposit_refunded_at")
    private OffsetDateTime depositRefundedAt;

    @Column(name = "deposit_refund_error", length = 500)
    private String depositRefundError;

    /** Admin gave back part of what the vendor kept (a second refund). */
    @Column(name = "deposit_adjust_paise")
    private Long depositAdjustPaise;

    @Column(name = "deposit_adjust_note", length = 500)
    private String depositAdjustNote;

    /** REQUESTED | REFUNDED | REFUND_FAILED */
    @Column(name = "deposit_adjust_status", length = 20)
    private String depositAdjustStatus;

    // ── Live tracking (V29) — pushed by vendor's browser geolocation ──
    @Column(name = "chef_lat")
    private Double chefLat;

    @Column(name = "chef_lng")
    private Double chefLng;

    @Column(name = "eta_minutes")
    private Integer etaMinutes;

    @Column(name = "location_updated_at")
    private OffsetDateTime locationUpdatedAt;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private OffsetDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private OffsetDateTime updatedAt;
}
