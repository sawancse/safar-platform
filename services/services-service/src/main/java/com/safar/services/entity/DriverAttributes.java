package com.safar.services.entity;

import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;

@Entity
@Table(name = "driver_attributes", schema = "services")
@DiscriminatorValue("DRIVER_HIRE")
@PrimaryKeyJoinColumn(name = "service_listing_id")
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class DriverAttributes extends ServiceListing {

    @Column(name = "agency_type", length = 30)
    private String agencyType;                      // INDIVIDUAL_DRIVER, SMALL_AGENCY, LARGE_AGENCY

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "trip_types", columnDefinition = "varchar(30)[]")
    private List<String> tripTypes;                 // LOCAL, OUTSTATION, AIRPORT, EVENT

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "car_types", columnDefinition = "varchar(30)[]")
    private List<String> carTypes;                  // HATCHBACK, SEDAN, SUV, LUXURY

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "transmissions", columnDefinition = "varchar(20)[]")
    private List<String> transmissions;             // MANUAL, AUTOMATIC

    @Column(name = "driver_count")
    private Integer driverCount;

    @Column(name = "experience_years_avg")
    private Integer experienceYearsAvg;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "languages_spoken", columnDefinition = "varchar(40)[]")
    private List<String> languagesSpoken;

    @Column(name = "uniform_provided")
    private Boolean uniformProvided;

    @Column(name = "outstation_max_days")
    private Integer outstationMaxDays;

    /** Partner's rate card as validated JSON (see DriverRateCard). Set only via the driver-rates endpoint. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "rate_card", columnDefinition = "jsonb")
    private java.util.Map<String, Object> rateCard;
}
