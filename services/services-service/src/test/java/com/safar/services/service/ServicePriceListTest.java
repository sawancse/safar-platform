package com.safar.services.service;

import java.time.LocalDate;
import java.util.Map;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServicePriceListTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static ServicePriceList.Priced price(String md) {
        return ServicePriceList.price(md, null, ServicePriceList.Overrides.NONE);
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
        before_gst.forEach((md, paise) -> assertThat(ServicePriceList.price(md.replace('\'', '"'), null, o).total()).as(md).isEqualTo(paise * 118 / 100));
        // the page still showed the old price
        assertThatThrownBy(() -> ServicePriceList.price("{\"type\":\"PANDIT_PUJA\",\"pujaKey\":\"car_puja\",\"breakdown\":{\"total\":177000}}", null, o))
                .hasMessageContaining("price has changed");
    }

    @Test
    void aRentalDepositIsPerPieceForTheWholeRental_andNotInTheTotal() throws Exception {
        var o = new ServicePriceList.Overrides(Map.of("APPLIANCE_DEPOSIT", Map.of("tandoor", 300_000L)));
        String md = "{'type':'APPLIANCE_RENTAL','items':[{'key':'tandoor','qty':2},{'key':'induction','qty':1}],"
                + "'deliveryDate':'2027-01-01','pickupDate':'2027-01-03','breakdown':{'deposit':%s},'deposit':{'totalPaise':5}}";
        ServicePriceList.Priced p = ServicePriceList.price(md.formatted("600000").replace('\'', '"'), null, o);
        assertThat(p.deposit()).isEqualTo(600_000);
        assertThat(p.total()).isEqualTo((2 * 180_000 * 3 + 30_000 * 3 + 30_000) * 118L / 100);
        JsonNode out = JSON.readTree(p.menuDescription());
        assertThat(out.at("/deposit/totalPaise").asLong()).isEqualTo(600_000);
        assertThat(out.at("/deposit/lines")).hasSize(1);
        // a page that shows no deposit, or an old one, can't charge the wrong amount
        assertThatThrownBy(() -> ServicePriceList.price(md.formatted("0").replace('\'', '"'), null, o)).hasMessageContaining("deposit has changed");
        // none set: nothing changes, and a made-up one is dropped
        ServicePriceList.Priced none = price(md.formatted("0").replace('\'', '"'));
        assertThat(none.deposit()).isZero();
        assertThat(JSON.readTree(none.menuDescription()).has("deposit")).isFalse();
    }

    private static final LocalDate WEDNESDAY = LocalDate.of(2027, 2, 10), SUNDAY = LocalDate.of(2027, 2, 14), FRIDAY = LocalDate.of(2027, 2, 19);

    private static ServicePriceList.Priced on(LocalDate date, String md) {
        return ServicePriceList.price(md.replace('\'', '"'), date, new ServicePriceList.Overrides(Map.of(
                "WEEKEND_PCT", Map.of("PANDIT_PUJA", 1_000L, "DESIGNER_CAKE", 700L, "APPLIANCE_RENTAL", 1_000L),
                "MUHURAT_PCT", Map.of("PANDIT_PUJA", 2_000L),
                "MUHURAT_DATE", Map.of(SUNDAY.toString(), 1L, FRIDAY.toString(), 1L))));
    }

    @Test
    void weekendAndMuhuratDaysCostMore_onlyTheHigherOneCounts() {
        String puja = "{'type':'PANDIT_PUJA','pujaKey':'car_puja'}";   // 1,500
        assertThat(on(WEDNESDAY, puja).total()).isEqualTo(177_000);
        assertThat(on(WEDNESDAY, puja).menuDescription()).doesNotContain("dateCharge");
        assertThat(on(SUNDAY.minusDays(1), puja).total()).isEqualTo(194_700);
        assertThat(on(FRIDAY, puja).total()).isEqualTo(212_400);
        assertThat(on(SUNDAY, puja).total()).isEqualTo(212_400);
        assertThat(on(SUNDAY, puja).menuDescription()).contains("\"dateCharge\":30000", "\"dateReason\":\"Muhurat day\"");
        // A service without rules has no extra
        assertThat(on(SUNDAY, "{'type':'EVENT_DECOR','decorKey':'birthday_balloon_arch'}").total()).isEqualTo(295_000);
        assertThatThrownBy(() -> on(null, puja)).hasMessageContaining("date");
    }

    @Test
    void theExtraIsInWholeRupees_andNotOnDelivery() {
        // Cake 1,800 + 500 + 10% eggless 180 = 2,480; 7% = 173.6 → 174
        assertThat(on(SUNDAY, "{'type':'DESIGNER_CAKE','weightKey':'1','cakeKey':'birthday_premium','eggless':true}").total())
                .isEqualTo(Math.round(265_400 * 1.18));
        // Appliances go by the delivery date, whatever event date the browser sends
        assertThat(on(WEDNESDAY, "{'type':'APPLIANCE_RENTAL','deliveryDate':'2027-02-14','pickupDate':'2027-02-15','items':[{'key':'tandoor','qty':1}]}").total())
                .isEqualTo(Math.round((360_000 + 36_000 + 30_000) * 1.18));
    }

    @Test
    void anOrdinaryDayPriceIsRefusedOnAWeekend() {
        assertThatThrownBy(() -> on(SUNDAY, "{'type':'PANDIT_PUJA','pujaKey':'car_puja','breakdown':{'total':177000}}"))
                .hasMessageContaining("price has changed");
        // A made-up extra from the browser is ignored
        assertThat(on(WEDNESDAY, "{'type':'PANDIT_PUJA','pujaKey':'car_puja','breakdown':{'dateCharge':-90000}}").total()).isEqualTo(177_000);
    }
}
