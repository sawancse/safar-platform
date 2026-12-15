package com.safar.services.entity;

import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;

/** Interior designer / design-build firm (V44). Priced after a site visit: REQUEST_FIRST + site-visit step. */
@Entity
@Table(name = "interior_designer_attributes", schema = "services")
@DiscriminatorValue("INTERIOR_DESIGNER")
@PrimaryKeyJoinColumn(name = "service_listing_id")
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class InteriorDesignerAttributes extends ServiceListing {

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "design_styles", columnDefinition = "varchar(40)[]")
    private List<String> designStyles;              // MODERN, CONTEMPORARY, MINIMAL, TRADITIONAL, ...

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "services_offered", columnDefinition = "varchar(40)[]")
    private List<String> servicesOffered;           // FULL_HOME, MODULAR_KITCHEN, WARDROBES, ...

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "project_types", columnDefinition = "varchar(40)[]")
    private List<String> projectTypes;              // APARTMENT, VILLA, OFFICE, ...

    @Column(name = "min_project_budget_rupees")
    private Integer minProjectBudgetRupees;

    @Column(name = "experience_years")
    private Integer experienceYears;

    @Column(name = "team_size")
    private Integer teamSize;

    @Column(name = "provides_3d_designs")
    private Boolean provides3dDesigns;

    @Column(name = "execution_included")
    private Boolean executionIncluded;

    @Column(name = "warranty_years")
    private Integer warrantyYears;

    @Column(name = "iiid_member")
    private Boolean iiidMember;
}
