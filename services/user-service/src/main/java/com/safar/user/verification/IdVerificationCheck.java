package com.safar.user.verification;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One call to an identity-check provider: the audit trail, and the counter behind the
 * daily attempt limit. Never holds a full Aadhaar, PAN, account or licence number,
 * only the last 4 characters.
 */
@Entity
@Table(name = "id_verification_checks", schema = "users")
@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class IdVerificationCheck {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "check_type", nullable = false, length = 30)
    private String checkType;

    @Column(nullable = false, length = 30)
    private String provider;

    @Column(nullable = false, length = 15)
    private String outcome;

    @Column(name = "input_masked", length = 40)
    private String inputMasked;

    @Column(name = "name_on_record", length = 200)
    private String nameOnRecord;

    @Column(name = "name_matches")
    private Boolean nameMatches;

    @Column(length = 100)
    private String reference;

    @Column(length = 300)
    private String message;

    private Double score;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private OffsetDateTime createdAt;
}
