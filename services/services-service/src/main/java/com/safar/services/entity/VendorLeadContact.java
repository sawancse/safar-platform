package com.safar.services.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.OffsetDateTime;
import java.util.UUID;

/** One call or message to a {@link VendorLead}, and how it went. */
@Entity
@Table(name = "vendor_lead_contacts", schema = "services")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class VendorLeadContact {

    public enum Outcome { MESSAGED, INTERESTED, CALL_BACK, NO_ANSWER, NOT_INTERESTED, WRONG_NUMBER }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "lead_id", nullable = false)
    private UUID leadId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Outcome outcome;

    @Column(length = 300)
    private String note;

    @Column(name = "created_by")
    private UUID createdBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;
}
