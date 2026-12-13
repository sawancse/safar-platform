package com.safar.services.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;
import java.util.Map;

/**
 * Wedding / event venue (V38). Per-plate menu packages + optional rental per session,
 * booked by date and session (LUNCH / DINNER / FULL_DAY).
 *
 * pricing and its copies (vegPlatePaise, nonvegPlatePaise, maxGuests) are read-only to
 * JSON binding: wizard create / PATCH can't set them; only the venue-pricing endpoint
 * does, after VenueRateCard has validated the card.
 */
@Entity
@Table(name = "venue_attributes", schema = "services")
@DiscriminatorValue("VENUE")
@PrimaryKeyJoinColumn(name = "service_listing_id")
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class VenueAttributes extends ServiceListing {

    @Column(name = "venue_type", length = 30)
    private String venueType;                   // BANQUET_HALL, LAWN, RESORT, HOTEL, FARMHOUSE, KALYANA_MANDAPAM, HERITAGE, ROOFTOP, CONVENTION_CENTRE

    @Column(length = 120)
    private String locality;

    @Column(columnDefinition = "TEXT")
    private String address;

    @Column(name = "rooms_count")
    private Integer roomsCount;

    @Column(name = "parking_capacity")
    private Integer parkingCapacity;

    @Column(name = "outside_catering_allowed")
    private Boolean outsideCateringAllowed;

    @Column(name = "outside_decor_allowed")
    private Boolean outsideDecorAllowed;

    @Column(name = "alcohol_allowed")
    private Boolean alcoholAllowed;

    @Column(name = "dj_allowed")
    private Boolean djAllowed;

    @Column(name = "late_night_allowed")
    private Boolean lateNightAllowed;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "amenities", columnDefinition = "varchar(40)[]")
    private List<String> amenities;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "photos", columnDefinition = "text[]")
    private List<String> photos;

    /** Validated rate card (see VenueRateCard). */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "pricing", columnDefinition = "jsonb")
    private Map<String, Object> pricing;

    /** Cheapest veg package per plate — browse filter copy of pricing. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @Column(name = "veg_plate_paise")
    private Long vegPlatePaise;

    /** Cheapest non-veg package per plate — browse filter copy of pricing. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @Column(name = "nonveg_plate_paise")
    private Long nonvegPlatePaise;

    /** Largest space's capacity — browse filter copy of pricing. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @Column(name = "max_guests")
    private Integer maxGuests;
}
