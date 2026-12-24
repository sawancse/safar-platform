package com.safar.services.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A prospective vendor the BD team found (JustDial look-up, field visit, referral…)
 * and imported, before they are invited. Inviting creates a {@link VendorInvite};
 * the invite then tracks opened / submitted / approved.
 */
@Entity
@Table(name = "vendor_leads", schema = "services")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class VendorLead {

    public static final java.util.Set<String> SOURCES = java.util.Set.of(
            "JUSTDIAL", "GOOGLE_MAPS", "FIELD_VISIT", "REFERRAL", "EXPO", "INDIAMART", "OTHER");
    public static final java.util.Set<String> STATUSES = java.util.Set.of(
            "NEW", "INVITED", "NOT_INTERESTED", "INVALID");

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 20)
    private String phone;

    @Column(name = "business_name", length = 200)
    private String businessName;

    @Column(name = "service_type", nullable = false, length = 40)
    private String serviceType;

    @Column(length = 80)
    private String city;

    @Column(length = 120)
    private String locality;

    @Builder.Default
    @Column(nullable = false, length = 20)
    private String source = "OTHER";

    @Column(columnDefinition = "TEXT")
    private String notes;

    @Builder.Default
    @Column(nullable = false, length = 20)
    private String status = "NEW";

    @Column(name = "invite_id")
    private UUID inviteId;

    @Column(name = "invited_at")
    private OffsetDateTime invitedAt;

    @Builder.Default
    @Column(name = "invite_count", nullable = false)
    private int inviteCount = 0;

    @Column(name = "status_note", length = 300)
    private String statusNote;

    /** First and latest real call or message (see {@link VendorLeadContact}); null = never contacted. */
    @Column(name = "first_contacted_at")
    private OffsetDateTime firstContactedAt;

    @Column(name = "last_contacted_at")
    private OffsetDateTime lastContactedAt;

    @Column(name = "last_outcome", length = 20)
    private String lastOutcome;

    @Builder.Default
    @Column(name = "unanswered_count", nullable = false)
    private int unansweredCount = 0;

    @Column(name = "follow_up_on")
    private java.time.LocalDate followUpOn;

    @Column(name = "created_by")
    private UUID createdBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;
}
