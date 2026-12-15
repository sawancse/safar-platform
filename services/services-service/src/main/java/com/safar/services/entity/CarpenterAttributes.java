package com.safar.services.entity;

import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;

/** Carpenter (V44): furniture, wardrobes, kitchens, repairs. Priced after a site visit: REQUEST_FIRST + site-visit step. */
@Entity
@Table(name = "carpenter_attributes", schema = "services")
@DiscriminatorValue("CARPENTER")
@PrimaryKeyJoinColumn(name = "service_listing_id")
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class CarpenterAttributes extends ServiceListing {

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "work_types", columnDefinition = "varchar(40)[]")
    private List<String> workTypes;                 // FURNITURE, WARDROBE, MODULAR_KITCHEN, REPAIR, ...

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "materials", columnDefinition = "varchar(40)[]")
    private List<String> materials;                 // PLYWOOD, MDF, HDHMR, SOLID_WOOD, ...

    @Column(name = "experience_years")
    private Integer experienceYears;

    @Column(name = "team_size")
    private Integer teamSize;

    @Column(name = "has_workshop")
    private Boolean hasWorkshop;

    @Column(name = "does_small_repairs")
    private Boolean doesSmallRepairs;

    @Column(name = "warranty_months")
    private Integer warrantyMonths;
}
