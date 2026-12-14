package com.safar.services.entity;

import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;

/** Tent house (V41): shamiana / pandal / waterproof tent suppliers for weddings and functions. */
@Entity
@Table(name = "tent_house_attributes", schema = "services")
@DiscriminatorValue("TENT_HOUSE")
@PrimaryKeyJoinColumn(name = "service_listing_id")
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class TentHouseAttributes extends ServiceListing {

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "tent_types", columnDefinition = "varchar(40)[]")
    private List<String> tentTypes;                 // WATERPROOF_PANDAL, SHAMIANA, GERMAN_HANGER, DOME, CANOPY, MANDAP

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "supplies", columnDefinition = "varchar(40)[]")
    private List<String> supplies;                  // CHAIRS, TABLES, SOFAS, STAGE, LIGHTING, GENERATOR, ...

    @Column(name = "max_covered_area_sqft")
    private Integer maxCoveredAreaSqft;

    @Column(name = "largest_event_handled_pax")
    private Integer largestEventHandledPax;

    @Column(name = "setup_included")
    private Boolean setupIncluded;

    @Column(name = "crew_size_default")
    private Integer crewSizeDefault;

    /** Days (setup to removal) the package price covers (V42). Null = 1. */
    @Column(name = "included_days")
    private Integer includedDays;

    /** Charge per day beyond includedDays, in rupees (V42). Null = not charged up front. */
    @Column(name = "extra_day_rupees")
    private Integer extraDayRupees;
}
