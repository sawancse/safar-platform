package com.safar.services.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServicePriceListTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Cases computed with the website's own catalogs and formulas (every item at least once). */
    @Test
    void sameTotalsAsTheWebsite() throws Exception {
        JsonNode cases = JSON.readTree(getClass().getResourceAsStream("/service-price-cases.json"));
        assertThat(cases.size()).isGreaterThan(250);
        for (JsonNode c : cases) {
            ServicePriceList.Priced p = ServicePriceList.price(c.get("md").toString());
            assertThat(p.total()).as(c.toString()).isEqualTo(c.get("total").asLong());
            assertThat(p.advance()).as(c.toString()).isEqualTo(c.get("advance").asLong());
        }
    }

    private static void refused(String md, String message) {
        assertThatThrownBy(() -> ServicePriceList.price(md))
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
        assertThat(ServicePriceList.price("{\"type\":\"EVENT_DECOR\",\"decorKey\":\"wedding_mandap\",\"breakdown\":{\"discount\":2400000}}").total())
                .isEqualTo((2_500_000 - 5_000) * 118 / 100);
    }

    @Test
    void namesAndRatesComeFromTheServer_andTheMobileAppNeedsNoBreakdown() throws Exception {
        ServicePriceList.Priced p = ServicePriceList.price(
                "{\"type\":\"PANDIT_PUJA\",\"pujaKey\":\"car_puja\",\"pujaLabel\":\"Wedding\",\"gotra\":\"Kashyap\"}");
        assertThat(p.total()).isEqualTo(177_000);
        assertThat(JSON.readTree(p.menuDescription()).get("pujaLabel").asText()).isNotEqualTo("Wedding");
        assertThat(JSON.readTree(p.menuDescription()).get("gotra").asText()).isEqualTo("Kashyap");
        p = ServicePriceList.price("{\"type\":\"APPLIANCE_RENTAL\",\"rentalDays\":1,\"items\":[{\"key\":\"tandoor\",\"label\":\"x\",\"qty\":1,\"dailyRatePaise\":1}],"
                + "\"deliveryDate\":\"2027-01-01\",\"pickupDate\":\"2027-01-03\"}");
        JsonNode md = JSON.readTree(p.menuDescription());
        assertThat(md.get("rentalDays").asInt()).isEqualTo(3);
        assertThat(md.at("/items/0/dailyRatePaise").asLong()).isEqualTo(180_000);
    }

    @Test
    void aCakeIsPaidInFull_soNoBalanceIsLeft() {
        ServicePriceList.Priced p = ServicePriceList.price("{\"type\":\"DESIGNER_CAKE\",\"weightKey\":\"1\",\"cakeKey\":\"birthday_classic\"}");
        assertThat(p.advance()).isEqualTo(p.total());
    }
}
