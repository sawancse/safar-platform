package com.safar.hotels.supplier.liteapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.hotels.supplier.HotelSupplierException;
import com.safar.hotels.supplier.model.SupplierModels.*;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LiteApiMapperTest {

    private final ObjectMapper om = new ObjectMapper();

    private JsonNode json(String s) throws Exception {
        return om.readTree(s.replace('\'', '"'));
    }

    @Test
    void classifyPlace_hotelBeatsCityBeatsArea() throws Exception {
        // Real /data/places types for "Taj Krishna", "Hyderabad", "Gachibowli", "Gachibowli Stadium"
        assertEquals(PlaceKind.HOTEL, LiteApiMapper.classifyPlace(json("['point_of_interest','lodging','resort_hotel','establishment']")));
        assertEquals(PlaceKind.CITY, LiteApiMapper.classifyPlace(json("['locality','geocode','political']")));
        assertEquals(PlaceKind.AREA, LiteApiMapper.classifyPlace(json("['geocode','political','sublocality','sublocality_level_1']")));
        assertEquals(PlaceKind.AREA, LiteApiMapper.classifyPlace(json("['stadium','point_of_interest','establishment']")));
        assertEquals(PlaceKind.AREA, LiteApiMapper.classifyPlace(json("['beach','natural_feature','establishment']")));   // "Calangute Beach"
        assertEquals(PlaceKind.LANDMARK, LiteApiMapper.classifyPlace(json("['point_of_interest','establishment']")));
        assertEquals(PlaceKind.LANDMARK, LiteApiMapper.classifyPlace(json("['route','geocode']")));   // "Novotel Hotel Road"
        assertEquals(PlaceKind.AREA, LiteApiMapper.classifyPlace(json("['airport','point_of_interest']")));
        assertEquals(PlaceKind.OTHER, LiteApiMapper.classifyPlace(json("['geocode','political']")));
        // Real types for "Goa" and "Kerala": states, not cities
        assertEquals(PlaceKind.STATE, LiteApiMapper.classifyPlace(json("['geocode','political','administrative_area_level_1']")));
        assertEquals(PlaceKind.STATE, LiteApiMapper.classifyPlace(json("['administrative_area_level_1','geocode','political']")));
        // A city that is also an admin area stays a city
        assertEquals(PlaceKind.CITY, LiteApiMapper.classifyPlace(json("['locality','administrative_area_level_2','political']")));
    }

    @Test
    void parsePlaceDetail_areaWithItsCity() throws Exception {
        JsonNode d = json("{'data':{'displayName':'Gachibowli','countryCode':'IN',"
                + "'location':{'latitude':17.44,'longitude':78.35},"
                + "'addressComponents':[{'longText':'Gachibowli','types':['sublocality_level_1']},"
                + "{'longText':'Hyderabad','types':['locality','political']},"
                + "{'longText':'Telangana','types':['administrative_area_level_1','political']}]}}");
        PlaceMatch m = LiteApiMapper.parsePlaceDetail(d, PlaceKind.AREA, "IN", "p1").orElseThrow();
        assertEquals("Gachibowli", m.name());
        assertEquals("Hyderabad", m.city());
        assertEquals("Telangana", m.state());
        assertEquals(17.44, m.latitude(), 1e-9);

        // A state: no city, and it is its own state
        JsonNode kerala = json("{'data':{'displayName':'Keralam','countryCode':'IN',"
                + "'location':{'latitude':10.16,'longitude':76.64},'addressComponents':[]}}");
        PlaceMatch k = LiteApiMapper.parsePlaceDetail(kerala, PlaceKind.STATE, "IN", "pk").orElseThrow();
        assertNull(k.city());
        assertEquals("Keralam", k.state());
        assertEquals("pk", k.placeId());

        assertTrue(LiteApiMapper.parsePlaceDetail(d, PlaceKind.AREA, "AE", "p1").isEmpty());   // other country
        assertTrue(LiteApiMapper.parsePlaceDetail(json("{'data':{'displayName':'X'}}"), PlaceKind.AREA, "IN", "p1").isEmpty());
    }

    @Test
    void toPaise_roundsHalfUp() {
        assertEquals(452376, LiteApiMapper.toPaise(4523.755));
        assertEquals(100, LiteApiMapper.toPaise(1));
        assertEquals(1, LiteApiMapper.toPaise(0.005));
    }

    @Test
    void parseRates_sumsRatesAndReadsPolicy() throws Exception {
        JsonNode root = json("""
            {'data':[{'hotelId':'lp1','roomTypes':[
              {'offerId':'OFF-B','rates':[
                 {'name':'Deluxe','boardName':'Room Only','retailRate':{
                    'total':[{'amount':3000.5,'currency':'INR'}],
                    'suggestedSellingPrice':[{'amount':3300,'currency':'INR'}],
                    'taxesAndFees':[{'included':false,'amount':200,'currency':'INR'},
                                    {'included':true,'amount':500,'currency':'INR'}]},
                  'cancellationPolicies':{'refundableTag':'RFN',
                    'cancelPolicyInfos':[{'cancelTime':'2026-12-30 12:00:00','amount':1500,'currency':'INR'}]}}]},
              {'offerId':'OFF-A','offerRetailRate':{'amount':2500,'currency':'INR'},'rates':[
                 {'name':'Standard','boardName':'Breakfast','retailRate':{'total':[{'amount':2400,'currency':'INR'}]},
                  'cancellationPolicies':{'refundableTag':'NRFN'}}]}
            ]}],
             'hotels':[{'id':'lp1','name':'Hotel One','city':'Hyderabad','stars':4,'main_photo':'p.jpg'}]}
            """);
        List<SupplierHotelRates> r = LiteApiMapper.parseRates(root);
        assertEquals(1, r.size());
        assertEquals("Hotel One", r.get(0).hotel().name());
        List<SupplierOffer> offers = r.get(0).offers();
        // sorted cheapest first; offerRetailRate wins over the per-rate sum
        assertEquals("OFF-A", offers.get(0).supplierOfferId());
        assertEquals(250000, offers.get(0).netPaise());
        assertFalse(offers.get(0).refundable());

        SupplierOffer b = offers.get(1);
        assertEquals(300050, b.netPaise());
        assertEquals(330000, b.suggestedSellingPaise());
        assertEquals(20000, b.payAtHotelPaise());          // only the included:false tax
        assertTrue(b.refundable());
        assertEquals(150000, b.cancelPenalties().get(0).amountPaise());
    }

    @Test
    void parseRates_skipsNonInrOfferWithoutFailingSearch() throws Exception {
        JsonNode root = json("""
            {'data':[{'hotelId':'lp2','roomTypes':[
              {'offerId':'USD','rates':[{'name':'X','retailRate':{'total':[{'amount':90,'currency':'USD'}]}}]},
              {'offerId':'INR','rates':[{'name':'Y','retailRate':{'total':[{'amount':900,'currency':'INR'}]}}]}]}]}
            """);
        List<SupplierHotelRates> r = LiteApiMapper.parseRates(root);
        assertEquals(1, r.get(0).offers().size());
        assertEquals("INR", r.get(0).offers().get(0).supplierOfferId());
    }

    @Test
    void parsePrebook_readsPriceFlagsAndStay() throws Exception {
        JsonNode root = json("""
            {'data':{'prebookId':'PB1','offerId':'OFF','hotelId':'lp1','currency':'INR',
              'checkin':'2027-01-10','checkout':'2027-01-12','price':5100.25,
              'suggestedSellingPrice':{'amount':5600,'currency':'INR'},
              'priceDifferencePercent':2,'cancellationChanged':false,'boardChanged':true,
              'roomTypes':[{'rates':[{'name':'Deluxe','boardName':'BB','adultCount':2,'childCount':1,
                 'retailRate':{'taxesAndFees':[{'included':false,'amount':100,'currency':'INR'}]},
                 'cancellationPolicies':{'refundableTag':'RFN'}}]}]}}
            """);
        PrebookResult p = LiteApiMapper.parsePrebook(root);
        assertEquals("PB1", p.prebookId());
        assertEquals(510025, p.netPaise());
        assertEquals(560000, p.suggestedSellingPaise());
        assertEquals(10000, p.payAtHotelPaise());
        assertTrue(p.priceChanged());
        assertTrue(p.boardChanged());
        assertEquals(LocalDate.of(2027, 1, 10), p.checkin());
        assertEquals(1, p.rooms());
        assertEquals(2, p.adults());
        assertEquals(1, p.children());
        assertTrue(p.refundable());
    }

    @Test
    void parsePrebook_rejectsNonInr() throws Exception {
        JsonNode root = json("{'data':{'prebookId':'PB','currency':'USD','price':10}}");
        assertThrows(HotelSupplierException.class, () -> LiteApiMapper.parsePrebook(root));
    }

    @Test
    void parseBookingAndCancelAndErrors() throws Exception {
        SupplierBookingResult b = LiteApiMapper.parseBooking(json(
                "{'data':{'bookingId':'BK1','status':'CONFIRMED','hotelConfirmationCode':'HC9','price':5100.25}}"));
        assertEquals("BK1", b.supplierBookingId());
        assertEquals(510025, b.chargedPaise());

        SupplierCancelResult c = LiteApiMapper.parseCancel(json(
                "{'data':{'bookingId':'BK1','status':'CANCELLED_WITH_CHARGES','cancellation_fee':1000,'refund_amount':4100.25,'currency':'INR'}}"));
        assertTrue(c.cancelled());
        assertEquals(100000, c.cancellationFeePaise());
        assertEquals(410025, c.supplierRefundPaise());

        JsonNode err = json("{'error':{'code':4005,'message':'duplicate'}}");
        assertEquals("4005", LiteApiMapper.errorCode(err));
        assertEquals("duplicate", LiteApiMapper.errorMessage(err));
        assertNull(LiteApiMapper.errorCode(json("{'data':{}}")));
        assertEquals("no availability found (provider price exceeds locked selling price)", LiteApiMapper.errorMessage(
                json("{'error':{'code':2001,'message':'no availability found','description':'provider price exceeds locked selling price'}}")));
        assertEquals("only description", LiteApiMapper.errorMessage(json("{'error':{'code':5000,'description':'only description'}}")));
    }

    @Test
    void parseContent_lenient() throws Exception {
        SupplierHotelContent c = LiteApiMapper.parseContent(json("""
            {'data':{'id':'lp1','name':'H','city':'Hyderabad','starRating':3,
              'location':{'latitude':17.4,'longitude':78.4},
              'hotelImages':[{'url':'a.jpg'},{'urlHd':'b-hd.jpg','url':'b.jpg'}],
              'hotelFacilities':['WiFi',{'name':'Pool'}],
              'checkinCheckoutTimes':{'checkin':'14:00','checkout':'11:00'}}}
            """));
        assertEquals(List.of("a.jpg", "b-hd.jpg"), c.photos());
        assertEquals(List.of("WiFi", "Pool"), c.facilities());
        assertEquals(3.0, c.stars());
        assertEquals(17.4, c.latitude());
        assertEquals("14:00", c.checkinTime());
    }
}
