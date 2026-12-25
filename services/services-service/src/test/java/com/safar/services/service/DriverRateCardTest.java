package com.safar.services.service;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DriverRateCardTest {

    static Map<String, Object> driverOnly() {
        return new HashMap<>(Map.of("hourlyBasePaise", 49_900, "baseHours", 4, "extraHourPaise", 10_000,
                "nightChargePaise", 20_000, "outstationDayPaise", 119_900, "nightAllowancePaise", 25_000));
    }

    static Map<String, Object> innovaPerKm() {   // Savaari-style: ₹16/km, min 80 km local / 250 km a day, fuel included
        Map<String, Object> m = new HashMap<>();
        m.put("id", "innova"); m.put("name", "Toyota Innova Crysta"); m.put("carType", "MUV"); m.put("seats", 7);
        m.put("fuelType", "DIESEL"); m.put("pricing", "PER_KM"); m.put("perKmPaise", 1_600);
        m.put("minKmLocal", 80); m.put("minKmPerDay", 250);
        m.put("driverAllowancePaise", 30_000); m.put("nightAllowancePaise", 30_000); m.put("fuel", "INCLUDED");
        return m;
    }

    static Map<String, Object> dzireDailyByMileage() {   // daily rent without fuel, fuel billed by mileage
        Map<String, Object> m = new HashMap<>();
        m.put("id", "dzire"); m.put("name", "Maruti Dzire"); m.put("carType", "SEDAN"); m.put("seats", 4);
        m.put("fuelType", "PETROL"); m.put("pricing", "DAILY"); m.put("dailyRentPaise", 1_800_00);
        m.put("kmIncludedPerDay", 300); m.put("extraKmPaise", 900);
        m.put("driverAllowancePaise", 0); m.put("nightAllowancePaise", 25_000);
        m.put("fuel", "BY_MILEAGE"); m.put("mileageKmpl", 18); m.put("fuelPricePaise", 105_00);
        return m;
    }

    static DriverRateCard.Card card() {
        return DriverRateCard.parse(Map.of("driverOnly", driverOnly(), "cars", List.of(innovaPerKm(), dzireDailyByMileage())));
    }

    @Test
    void driverOnlyLocalWithExtraHoursAndNight() {
        var e = DriverRateCard.estimate(card(), new DriverRateCard.Trip("DRIVER_ONLY", null, "LOCAL", 6, 1, 0, "18:00"));
        // 499 + 2×100 + night 200 (18:00 + 6h = midnight)
        assertThat(e.subtotal()).isEqualTo(49_900 + 20_000 + 20_000);
        assertThat(e.gstPct()).isEqualTo(18);
        assertThat(e.total()).isEqualTo(e.subtotal() + Math.round(e.subtotal() * 0.18));
    }

    @Test
    void driverOnlyOutstation() {
        var e = DriverRateCard.estimate(card(), new DriverRateCard.Trip("DRIVER_ONLY", null, "OUTSTATION", 0, 3, 600, "06:00"));
        assertThat(e.subtotal()).isEqualTo(3 * 119_900 + 2 * 25_000);
    }

    @Test
    void perKmLocalChargesTheMinimum() {
        var e = DriverRateCard.estimate(card(), new DriverRateCard.Trip("WITH_CAR", "innova", "LOCAL", 8, 1, 40, "10:00"));
        // 80 km minimum × ₹16 + 1 day driver allowance ₹300
        assertThat(e.subtotal()).isEqualTo(80 * 1_600 + 30_000);
        assertThat(e.gstPct()).isEqualTo(5);
        assertThat(e.lines().get(0).label()).contains("minimum 80 km");
    }

    @Test
    void perKmOutstationUsesMinimumPerDayOrActual() {
        var shortTrip = DriverRateCard.estimate(card(), new DriverRateCard.Trip("WITH_CAR", "innova", "OUTSTATION", 0, 2, 300, "06:00"));
        assertThat(shortTrip.subtotal()).isEqualTo(500 * 1_600 + 2 * 30_000 + 30_000);   // 2×250 km minimum
        var longTrip = DriverRateCard.estimate(card(), new DriverRateCard.Trip("WITH_CAR", "innova", "OUTSTATION", 0, 2, 700, "06:00"));
        assertThat(longTrip.subtotal()).isEqualTo(700 * 1_600 + 2 * 30_000 + 30_000);
    }

    @Test
    void dailyRentExtraKmAndFuelByMileage() {
        var e = DriverRateCard.estimate(card(), new DriverRateCard.Trip("WITH_CAR", "dzire", "OUTSTATION", 0, 2, 720, "06:00"));
        long rent = 2 * 1_800_00;
        long extraKm = (720 - 600) * 900;
        long night = 25_000;
        long fuel = Math.round(720 / 18.0 * 105_00);    // 40 L × ₹105
        assertThat(e.subtotal()).isEqualTo(rent + extraKm + night + fuel);
        assertThat(e.lines()).anyMatch(l -> l.label().startsWith("Fuel, 720 km"));
    }

    @Test
    void fuelIncludedAndCustomerPaysAddNoFuelLine() {
        Map<String, Object> c = innovaPerKm();
        c.put("fuel", "CUSTOMER_PAYS");
        var card = DriverRateCard.parse(Map.of("cars", List.of(c)));
        var e = DriverRateCard.estimate(card, new DriverRateCard.Trip("WITH_CAR", "innova", "LOCAL", 8, 1, 100, "10:00"));
        assertThat(e.lines()).noneMatch(l -> l.label().startsWith("Fuel"));
        assertThat(e.notes()).anyMatch(n -> n.contains("pay for fuel"));
    }

    @Test
    void validationErrors() {
        assertThatThrownBy(() -> DriverRateCard.parse(Map.of("cars", List.of())))
                .hasMessageContaining("at least one car");
        Map<String, Object> bad = innovaPerKm();
        bad.put("perKmPaise", 50_000);   // ₹500/km
        assertThatThrownBy(() -> DriverRateCard.parse(Map.of("cars", List.of(bad)))).hasMessageContaining("rate per km");
        Map<String, Object> noMileage = dzireDailyByMileage();
        noMileage.remove("mileageKmpl");
        assertThatThrownBy(() -> DriverRateCard.parse(Map.of("cars", List.of(noMileage)))).hasMessageContaining("mileage");
        var onlyCars = DriverRateCard.parse(Map.of("cars", List.of(innovaPerKm())));
        assertThatThrownBy(() -> DriverRateCard.estimate(onlyCars, new DriverRateCard.Trip("DRIVER_ONLY", null, "LOCAL", 4, 1, 0, "10:00")))
                .hasMessageContaining("doesn't offer a driver");
    }

    @Test
    void roundTripsThroughMap() {
        var again = DriverRateCard.parse(DriverRateCard.toMap(card()));
        assertThat(again).isEqualTo(card());
    }

    static final String PHOTO = "https://api.bhramankaro.com/api/v1/media/files/service-items/u1/1735100000000-ab12.jpeg";

    static Map<String, Object> offer(int pct) {
        return new HashMap<>(Map.of("title", "Wedding season offer", "percentOff", pct, "from", "2027-01-01", "to", "2027-01-31"));
    }

    static DriverRateCard.Card cardWithExtras() {
        Map<String, Object> car = innovaPerKm();
        car.put("photos", List.of(PHOTO));
        return DriverRateCard.parse(Map.of("cars", List.of(car), "photos", List.of(PHOTO), "offer", offer(10)));
    }

    @Test
    void offerComesOffBeforeGstAndOnlyInsideItsDates() {
        var card = cardWithExtras();
        var trip = new DriverRateCard.Trip("WITH_CAR", "innova", "LOCAL", 8, 1, 40, "10:00");
        long full = 80 * 1_600 + 30_000;
        var e = DriverRateCard.estimate(card, trip, card.offerFor(java.time.LocalDate.of(2027, 1, 31)));
        assertThat(e.subtotal()).isEqualTo(full - full / 10);
        assertThat(e.gst()).isEqualTo(Math.round((full - full / 10) * 0.05));
        assertThat(e.lines().stream().mapToLong(DriverRateCard.Line::paise).sum()).isEqualTo(e.subtotal());
        assertThat(card.offerFor(java.time.LocalDate.of(2026, 12, 31))).isNull();
        assertThat(card.offerFor(java.time.LocalDate.of(2027, 2, 1))).isNull();
        assertThat(DriverRateCard.estimate(card, trip, null).subtotal()).isEqualTo(full);
    }

    @Test
    void photosAndOfferRoundTripAndSnapshotsDropPhotos() {
        var card = cardWithExtras();
        assertThat(DriverRateCard.parse(DriverRateCard.toMap(card))).isEqualTo(card);
        assertThat(DriverRateCard.carMap(card.car("innova").withoutPhotos())).doesNotContainKey("photos");
    }

    @Test
    void refusesBadPhotosAndOffers() {
        for (String bad : List.of("https://evil.example/a.jpg", "javascript:alert(1)", "http://api.bhramankaro.com/a.jpg", PHOTO + "?x=1")) {
            assertThatThrownBy(() -> DriverRateCard.parse(Map.of("cars", List.of(innovaPerKm()), "photos", List.of(bad))))
                    .hasMessageContaining("upload it again");
        }
        var nine = java.util.stream.IntStream.range(0, 9).mapToObj(i -> PHOTO.replace("ab12", "ab" + i)).toList();
        assertThatThrownBy(() -> DriverRateCard.parse(Map.of("cars", List.of(innovaPerKm()), "photos", nine))).hasMessageContaining("at most 8");
        for (var bad : List.of(Map.of("percentOff", 51), Map.of("percentOff", 0), Map.of("title", ""), Map.of("to", "2026-12-01"),
                Map.of("to", "2027-12-01"), Map.of("from", "soon"))) {
            Map<String, Object> o = offer(10);
            o.putAll(bad);
            assertThatThrownBy(() -> DriverRateCard.parse(Map.of("cars", List.of(innovaPerKm()), "offer", o))).hasMessageContaining("Offer");
        }
    }
}
