package com.safar.user.entity;

import com.safar.user.entity.enums.KycStatus;
import com.safar.user.security.EncryptedFieldConverter;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "host_kyc", schema = "users")
@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class HostKyc {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false, unique = true)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private KycStatus status = KycStatus.NOT_STARTED;

    // Step 1: Identity
    @Column(name = "full_legal_name")
    private String fullLegalName;

    @Column(name = "date_of_birth")
    private LocalDate dateOfBirth;

    @Column(name = "aadhaar_number")
    @Convert(converter = EncryptedFieldConverter.class)
    private String aadhaarNumber;

    @Column(name = "aadhaar_verified")
    @Builder.Default
    private Boolean aadhaarVerified = false;

    @Column(name = "pan_number")
    @Convert(converter = EncryptedFieldConverter.class)
    private String panNumber;

    @Column(name = "pan_verified")
    @Builder.Default
    private Boolean panVerified = false;

    // Document uploads
    @Column(name = "aadhaar_front_url", length = 500)
    private String aadhaarFrontUrl;

    @Column(name = "aadhaar_back_url", length = 500)
    private String aadhaarBackUrl;

    @Column(name = "pan_url", length = 500)
    private String panUrl;

    @Column(name = "selfie_url", length = 500)
    private String selfieUrl;

    // Face video KYC (alternative to selfie): short recording + the code spoken in it
    @Column(name = "face_video_url", length = 500)
    private String faceVideoUrl;

    @Column(name = "face_video_code", length = 12)
    private String faceVideoCode;

    // Admin review of the face video: PENDING | APPROVED | REJECTED
    @Column(name = "face_video_status", length = 20)
    private String faceVideoStatus;

    @Column(name = "face_video_reviewed_at")
    private java.time.OffsetDateTime faceVideoReviewedAt;

    @Column(name = "face_video_reviewed_by")
    private UUID faceVideoReviewedBy;

    @Column(name = "face_video_reject_reason", length = 500)
    private String faceVideoRejectReason;

    // Step 2: Address
    @Column(name = "address_line1")
    private String addressLine1;

    @Column(name = "address_line2")
    private String addressLine2;

    private String city;
    private String state;
    private String pincode;

    // Step 3: Bank details
    @Column(name = "bank_account_name")
    private String bankAccountName;

    @Column(name = "bank_account_number")
    @Convert(converter = EncryptedFieldConverter.class)
    private String bankAccountNumber;

    @Column(name = "bank_ifsc")
    @Convert(converter = EncryptedFieldConverter.class)
    private String bankIfsc;

    @Column(name = "bank_name")
    private String bankName;

    @Column(name = "bank_verified")
    @Builder.Default
    private Boolean bankVerified = false;

    @Column(name = "razorpay_linked_account_id", length = 100)
    private String razorpayLinkedAccountId;

    // Step 4: Business (optional)
    @Column(length = 15)
    private String gstin;

    @Column(name = "gst_verified")
    @Builder.Default
    private Boolean gstVerified = false;

    @Column(name = "business_name")
    private String businessName;

    @Column(name = "business_type", length = 50)
    private String businessType;

    // Automatic identity checks (V36). verificationProvider null = checked by the old
    // flow, which marked everything verified without checking.
    @Column(name = "verification_provider", length = 30)
    private String verificationProvider;

    @Column(name = "pan_name_on_record", length = 200)
    private String panNameOnRecord;

    @Column(name = "pan_verified_at")
    private OffsetDateTime panVerifiedAt;

    @Column(name = "aadhaar_otp_ref", length = 100)
    private String aadhaarOtpRef;

    @Column(name = "aadhaar_otp_sent_at")
    private OffsetDateTime aadhaarOtpSentAt;

    @Column(name = "aadhaar_name_on_record", length = 200)
    private String aadhaarNameOnRecord;

    @Column(name = "aadhaar_verified_at")
    private OffsetDateTime aadhaarVerifiedAt;

    @Column(name = "bank_name_on_record", length = 200)
    private String bankNameOnRecord;

    @Column(name = "bank_verified_at")
    private OffsetDateTime bankVerifiedAt;

    @Column(name = "gst_name_on_record", length = 200)
    private String gstNameOnRecord;

    @Column(name = "face_match_score")
    private Double faceMatchScore;

    /** Short notes from the checks for our team, e.g. "Bank: name at bank differs". */
    @Column(name = "check_notes", length = 1000)
    private String checkNotes;

    // Meta
    @Column(name = "submitted_at")
    private OffsetDateTime submittedAt;

    @Column(name = "verified_at")
    private OffsetDateTime verifiedAt;

    @Column(name = "rejected_at")
    private OffsetDateTime rejectedAt;

    @Column(name = "rejection_reason", columnDefinition = "TEXT")
    private String rejectionReason;

    @Column(name = "verified_by")
    private UUID verifiedBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private OffsetDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private OffsetDateTime updatedAt;
}
