package com.safar.services.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;
import java.util.UUID;

/** One photo of a rented item, taken at delivery or return by the vendor or the customer. */
@Entity
@Table(name = "rental_photos", schema = "chefs")
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class RentalPhoto {

    public static final String DELIVERY = "DELIVERY";
    public static final String RETURN = "RETURN";
    public static final String VENDOR = "VENDOR";
    public static final String CUSTOMER = "CUSTOMER";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "event_booking_id", nullable = false)
    private UUID eventBookingId;

    @Column(nullable = false, length = 10)
    private String stage;

    @Column(nullable = false, length = 10)
    private String side;

    @Column(name = "item_key", nullable = false, length = 80)
    private String itemKey;

    @Column(name = "file_key", nullable = false, length = 200)
    private String fileKey;

    /** Our clock, never the phone's. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;
}
