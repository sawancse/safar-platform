package com.safar.services.entity;

import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;

/** Mehndi artist (V42): bridal and guest mehndi, priced per package / per hand via storefront items. */
@Entity
@Table(name = "mehendi_attributes", schema = "services")
@DiscriminatorValue("MEHENDI")
@PrimaryKeyJoinColumn(name = "service_listing_id")
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class MehendiAttributes extends ServiceListing {

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "mehendi_styles", columnDefinition = "varchar(40)[]")
    private List<String> mehendiStyles;             // BRIDAL, ARABIC, RAJASTHANI, INDO_ARABIC, ...

    @Column(name = "organic_henna")
    private Boolean organicHenna;

    @Column(name = "team_size")
    private Integer teamSize;

    @Column(name = "guest_hands_per_hour")
    private Integer guestHandsPerHour;

    @Column(name = "experience_years")
    private Integer experienceYears;

    @Column(name = "travels_to_venue")
    private Boolean travelsToVenue;
}
