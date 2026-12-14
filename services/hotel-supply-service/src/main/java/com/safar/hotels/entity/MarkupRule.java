package com.safar.hotels.entity;

import com.safar.hotels.supplier.HotelSupplier;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Admin-set markup. Null supplier/city/minStars = "any". The best match wins:
 * highest priority, then most specific (supplier, city, stars each count one).
 */
@Entity
@Table(name = "markup_rules", schema = "hotels")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MarkupRule {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private HotelSupplier supplier;

    private String city;

    private Integer minStars;

    @Column(nullable = false, precision = 5, scale = 2)
    private BigDecimal percent;

    @Builder.Default
    @Column(nullable = false)
    private Long fixedPaise = 0L;

    @Builder.Default
    @Column(nullable = false)
    private Integer priority = 0;

    @Builder.Default
    @Column(nullable = false)
    private Boolean active = true;

    private String note;

    @CreationTimestamp
    private Instant createdAt;
}
