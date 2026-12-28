package com.safar.services.entity;

import com.safar.services.security.EncryptedFieldConverter;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Where a vendor is paid: a bank account or a UPI ID (one per vendor user). See V35, V60. */
@Entity
@Table(name = "vendor_bank_accounts", schema = "services")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VendorBankAccount {

    public static final String PENDING = "PENDING";
    public static final String VERIFIED = "VERIFIED";
    public static final String REJECTED = "REJECTED";

    public static final String BANK = "BANK";
    public static final String UPI = "UPI";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "vendor_user_id", nullable = false, unique = true)
    private UUID vendorUserId;

    @Builder.Default
    @Column(nullable = false, length = 10)
    private String method = BANK;

    @Convert(converter = EncryptedFieldConverter.class)
    @Column(name = "upi_id_enc", columnDefinition = "TEXT")
    private String upiId;

    @Column(name = "account_holder_name", nullable = false, length = 120)
    private String accountHolderName;

    @Convert(converter = EncryptedFieldConverter.class)
    @Column(name = "account_number_enc", columnDefinition = "TEXT")
    private String accountNumber;

    @Column(name = "account_last4", length = 4)
    private String accountLast4;

    @Column(length = 11)
    private String ifsc;

    @Column(name = "bank_name", length = 120)
    private String bankName;

    @Column(length = 160)
    private String branch;

    @Column(name = "proof_url", nullable = false, columnDefinition = "TEXT")
    private String proofUrl;

    @Builder.Default
    @Column(nullable = false, length = 20)
    private String status = PENDING;

    @Column(name = "rejection_reason", columnDefinition = "TEXT")
    private String rejectionReason;

    @Column(name = "verified_by")
    private UUID verifiedBy;

    @Column(name = "verified_at")
    private OffsetDateTime verifiedAt;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private OffsetDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private OffsetDateTime updatedAt;
}
