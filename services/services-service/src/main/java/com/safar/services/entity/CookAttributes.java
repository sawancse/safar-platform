package com.safar.services.entity;

import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;
import java.util.UUID;

/** Cook or caterer (V66). Customers book on the cook's page, see CookVendorService. */
@Entity
@Table(name = "cook_attributes", schema = "services")
@DiscriminatorValue("COOK")
@PrimaryKeyJoinColumn(name = "service_listing_id")
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class CookAttributes extends ServiceListing {

    /** The cook's page (chefs.chef_profiles). Set on approval, never by the vendor. */
    @Column(name = "chef_profile_id")
    private UUID chefProfileId;

    @Column(name = "chef_type", length = 30)
    private String chefType;                        // ChefType

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "cuisines", columnDefinition = "varchar(40)[]")
    private List<String> cuisines;

    @Column(name = "specialties", columnDefinition = "TEXT")
    private String specialties;

    @Column(name = "localities", columnDefinition = "TEXT")
    private String localities;

    @Column(name = "languages", length = 500)
    private String languages;

    @Column(name = "experience_years")
    private Integer experienceYears;

    @Column(name = "daily_rate_rupees")
    private Integer dailyRateRupees;

    @Column(name = "monthly_rate_rupees")
    private Integer monthlyRateRupees;

    @Column(name = "event_plate_rupees")
    private Integer eventPlateRupees;

    @Column(name = "event_min_pax")
    private Integer eventMinPax;

    @Column(name = "event_max_pax")
    private Integer eventMaxPax;
}
