package com.safar.services.entity;

import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;

@Entity
@Table(name = "appliance_rental_attributes", schema = "services")
@DiscriminatorValue("APPLIANCE_RENTAL")
@PrimaryKeyJoinColumn(name = "service_listing_id")
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class ApplianceRentalAttributes extends ServiceListing {

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "rental_categories", columnDefinition = "varchar(40)[]")
    private List<String> rentalCategories;          // COOKING, WARMING, PREP, BEVERAGE, UTENSILS, CROCKERY, SERVING

    @Column(name = "delivery_mode", length = 20)
    private String deliveryMode;                    // SELF, PARTNER, PICKUP_ONLY

    @Column(name = "setup_assistance")
    private Boolean setupAssistance;

    @Column(name = "cleaning_included")
    private Boolean cleaningIncluded;

    @Column(name = "min_rental_days")
    private Integer minRentalDays;

    @Column(name = "security_deposit_paise")
    private Long securityDepositPaise;

    @Column(name = "max_event_pax")
    private Integer maxEventPax;
}
