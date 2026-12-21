package com.safar.user.agreement;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Agreement between the platform and one partner (host, vendor or driver). See V37. */
@Entity
@Table(name = "partner_agreements", schema = "users")
@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class PartnerAgreement {

    public enum PartnerType { HOST, VENDOR, DRIVER }
    public enum Status { PENDING_SIGNATURE, SIGNED, SUPERSEDED }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "partner_type", nullable = false, length = 20)
    private PartnerType partnerType;

    @Column(name = "template_version", nullable = false, length = 30)
    private String templateVersion;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "reference_no", nullable = false, unique = true, length = 30)
    private String referenceNo;

    @Column(name = "partner_name", nullable = false, length = 200)
    private String partnerName;

    @Column(name = "business_name", length = 200)
    private String businessName;

    @Column(name = "source_ref", length = 100)
    private String sourceRef;

    @Column(name = "content_html", nullable = false, columnDefinition = "TEXT")
    private String contentHtml;

    @Column(name = "content_sha256", nullable = false, length = 64)
    private String contentSha256;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "signed_at")
    private OffsetDateTime signedAt;

    @Column(name = "signed_name", length = 200)
    private String signedName;

    @Column(name = "signed_ip", length = 64)
    private String signedIp;

    @Column(name = "signed_user_agent", length = 300)
    private String signedUserAgent;

    @Column(name = "sign_method", length = 30)
    private String signMethod;

    @Column(name = "superseded_at")
    private OffsetDateTime supersededAt;
}
