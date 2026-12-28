package com.safar.services.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServicePriceListTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static ServicePriceList.Priced price(String md) {
        return ServicePriceList.price(md, ServicePriceList.Overrides.NONE);
    }

    /** Cases computed with the website's own catalogs and formulas (every item at least once). */
    @Test
    void sameTotalsAsTheWebsite() throws Exception {
        JsonNode cases = JSON.readTree(getClass().getResourceAsStream("/service-price-cases.json"));
        assertThat(cases.size()).isGreaterThan(250);
        for (JsonNode c : cases) {
            ServicePriceList.Priced p = price(c.get("md").toString());
            assertThat(p.total()).as(c.toString()).isEqualTo(c.get("total").asLong());
            assertThat(p.advance()).as(c.toString()).isEqualTo(c.get("advance").asLong());
        }
    }

    private static void refused(String md, String message) {
        assertThatThrownBy(() -> price(md))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(message);
    }

    @Test
    void aTotalMadeUpInTheBrowserIsRefused() {
        refused("{\"type\":\"EVENT_DECOR\",\"decorKey\":\"wedding_mandap\",\"breakdown\":{\"total\":100,\"advance\":60}}", "price has changed");
        refused("{\"type\":\"EVENT_DECOR\",\"decorKey\":\"nope\"}", "Choose a decoration");
        refused("{\"type\":\"STAFF_HIRE\",\"role\":\"waiter\",\"count\":-3,\"hours\":4}", "between 1 and 100");
        refused("{\"type\":\"STAFF_HIRE\",\"role\":\"waiter\",\"count\":1.5,\"hours\":4}", "between 1 and 100");
        refused("{\"type\":\"APPLIANCE_RENTAL\",\"items\":[{\"key\":\"tandoor\",\"qty\":1}],\"deliveryDate\":\"2027-01-05\",\"pickupDate\":\"2027-01-01\"}", "dates");
        refused("{\"type\":\"APPLIANCE_RENTAL\",\"items\":[],\"deliveryDate\":\"2027-01-01\",\"pickupDate\":\"2027-01-01\"}", "at least one");
    }

    @Test
    void theCouponIsNeverWorthMoreThanItsFixedAmount() {
        assertThat(price("{\"type\":\"EVENT_DECOR\",\"decorKey\":\"wedding_mandap\",\"breakdown\":{\"discount\":2400000}}").total())
                .isEqualTo((2_500_000 - 5_000) * 118 / 100);
    }

    @Test
    void namesAndRatesComeFromTheServer_andTheMobileAppNeedsNoBreakdown() throws Exception {
        ServicePriceList.Priced p = price(
                "{\"type\":\"PANDIT_PUJA\",\"pujaKey\":\"car_puja\",\"pujaLabel\":\"Wedding\",\"gotra\":\"Kashyap\"}");
        assertThat(p.total()).isEqualTo(177_000);
        assertThat(JSON.readTree(p.menuDescription()).get("pujaLabel").asText()).isNotEqualTo("Wedding");
        assertThat(JSON.readTree(p.menuDescription()).get("gotra").asText()).isEqualTo("Kashyap");
        p = price("{\"type\":\"APPLIANCE_RENTAL\",\"rentalDays\":1,\"items\":[{\"key\":\"tandoor\",\"label\":\"x\",\"qty\":1,\"dailyRatePaise\":1}],"
                + "\"deliveryDate\":\"2027-01-01\",\"pickupDate\":\"2027-01-03\"}");
        JsonNode md = JSON.readTree(p.menuDescription());
        assertThat(md.get("rentalDays").asInt()).isEqualTo(3);
        assertThat(md.at("/items/0/dailyRatePaise").asLong()).isEqualTo(180_000);
    }

    @Test
    void aCakeIsPaidInFull_soNoBalanceIsLeft() {
        ServicePriceList.Priced p = price("{\"type\":\"DESIGNER_CAKE\",\"weightKey\":\"1\",\"cakeKey\":\"birthday_classic\"}");
        assertThat(p.advance()).isEqualTo(p.total());
    }

    @Test
    void aPriceSetByAnAdminReplacesTheStandardOne() throws Exception {
        var o = new ServicePriceList.Overrides(java.util.Map.of(
                "PUJA", java.util.Map.of("car_puja", 200_000L), "CAKE_WEIGHT", java.util.Map.of("1", 200_000L),
                "CAKE_DESIGN", java.util.Map.of("wedding_mini", 100_000L), "DECOR", java.util.Map.of("wedding_mandap", 3_000_000L),
                "GENRE", java.util.Map.of("SUFI", 1_000_000L), "STAFF", java.util.Map.of("waiter", 100_000L),
                "STAFF_EXTRA_HOUR", java.util.Map.of("waiter", 30_000L), "APPLIANCE", java.util.Map.of("tandoor", 200_000L),
                "FEE", java.util.Map.of("sound_equipment", 300_000L, "appliance_delivery", 50_000L)));
        java.util.Map<String, Long> before_gst = java.util.Map.of(
                "{'type':'PANDIT_PUJA','pujaKey':'car_puja'}", 200_000L,
                "{'type':'PANDIT_PUJA','pujaKey':'namkaran'}", 500_000L,
                "{'type':'DESIGNER_CAKE','weightKey':'1','cakeKey':'wedding_mini','eggless':true}", 320_000L,
                "{'type':'EVENT_DECOR','decorKey':'wedding_mandap'}", 3_000_000L,
                "{'type':'LIVE_MUSIC','genre':'SUFI','preference':'WITH_SOUND'}", 1_300_000L,
                "{'type':'STAFF_HIRE','role':'waiter','count':2,'hours':6}", 320_000L,
                "{'type':'APPLIANCE_RENTAL','items':[{'key':'tandoor','qty':2}],'deliveryDate':'2027-01-01','pickupDate':'2027-01-02'}", 850_000L);
        before_gst.forEach((md, paise) -> assertThat(ServicePriceList.price(md.replace('\'', '"'), o).total()).as(md).isEqualTo(paise * 118 / 100));
        // the page still showed the old price
        assertThatThrownBy(() -> ServicePriceList.price("{\"type\":\"PANDIT_PUJA\",\"pujaKey\":\"car_puja\",\"breakdown\":{\"total\":177000}}", o))
                .hasMessageContaining("price has changed");
    }
}
