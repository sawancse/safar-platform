package com.safar.services.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;
import java.util.UUID;

/** What the vendor recorded at delivery, and the damage claim after the return. One per booking. */
@Entity
@Table(name = "rental_checks", schema = "chefs")
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class RentalCheck {

    public static final String WAITING = "WAITING";
    public static final String DISPUTED = "DISPUTED";
    public static final String NO_ANSWER = "NO_ANSWER";
    public static final String AGREED = "AGREED";
    public static final String DECIDED = "DECIDED";

    @Id
    @Column(name = "event_booking_id")
    private UUID eventBookingId;

    @Column(nullable = false)
    private boolean working;

    @Column(name = "delivery_note", length = 500)
    private String deliveryNote;

    @Column(name = "claim_status", length = 20)
    private String claimStatus;

    @Column(name = "claim_lines", columnDefinition = "TEXT")
    private String claimLines;

    @Column(name = "claim_paise")
    private Long claimPaise;

    @Column(name = "claimed_at")
    private OffsetDateTime claimedAt;

    @Column(name = "answer_by")
    private OffsetDateTime answerBy;

    @Column(name = "customer_note", length = 500)
    private String customerNote;

    @Column(name = "answered_at")
    private OffsetDateTime answeredAt;

    @Column(name = "decided_paise")
    private Long decidedPaise;

    @Column(name = "decided_note", length = 500)
    private String decidedNote;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "decided_at")
    private OffsetDateTime decidedAt;
}
