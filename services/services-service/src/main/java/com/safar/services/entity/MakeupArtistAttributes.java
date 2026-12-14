package com.safar.services.entity;

import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;

/** Makeup artist (V43): bridal / party makeup, priced per package via storefront items. */
@Entity
@Table(name = "makeup_artist_attributes", schema = "services")
@DiscriminatorValue("MAKEUP_ARTIST")
@PrimaryKeyJoinColumn(name = "service_listing_id")
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class MakeupArtistAttributes extends ServiceListing {

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "makeup_styles", columnDefinition = "varchar(40)[]")
    private List<String> makeupStyles;              // BRIDAL, ENGAGEMENT, PARTY, HD, AIRBRUSH, ...

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "services_offered", columnDefinition = "varchar(40)[]")
    private List<String> servicesOffered;           // HAIRSTYLING, SAREE_DRAPING, ...

    @Column(name = "brands_used", length = 200)
    private String brandsUsed;

    @Column(name = "team_size")
    private Integer teamSize;

    @Column(name = "experience_years")
    private Integer experienceYears;

    @Column(name = "travels_to_venue")
    private Boolean travelsToVenue;

    @Column(name = "has_studio")
    private Boolean hasStudio;
}
