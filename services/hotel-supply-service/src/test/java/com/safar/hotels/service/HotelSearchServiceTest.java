package com.safar.hotels.service;

import com.safar.hotels.supplier.model.SupplierModels.Occupancy;
import com.safar.hotels.supplier.model.SupplierModels.PlaceKind;
import com.safar.hotels.supplier.model.SupplierModels.PlaceMatch;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HotelSearchServiceTest {

    @Test
    void occupancies_spreadAdultsAndChildren() {
        List<Occupancy> o = HotelSearchService.occupancies(2, 5, List.of(4, 9, 12));
        assertEquals(3, o.get(0).adults());
        assertEquals(2, o.get(1).adults());
        assertEquals(List.of(4, 12), o.get(0).childrenAges());
        assertEquals(List.of(9), o.get(1).childrenAges());
    }

    @Test
    void validateStay_rules() {
        LocalDate in = LocalDate.now().plusDays(5);
        assertDoesNotThrow(() -> HotelSearchService.validateStay(in, in.plusDays(2), 1, 2, null));
        assertThrows(IllegalArgumentException.class, () -> HotelSearchService.validateStay(LocalDate.now().minusDays(1), in, 1, 2, null));
        assertThrows(IllegalArgumentException.class, () -> HotelSearchService.validateStay(in, in, 1, 2, null));
        assertThrows(IllegalArgumentException.class, () -> HotelSearchService.validateStay(in, in.plusDays(31), 1, 2, null));
        assertThrows(IllegalArgumentException.class, () -> HotelSearchService.validateStay(in, in.plusDays(1), 2, 1, null));
        assertThrows(IllegalArgumentException.class, () -> HotelSearchService.validateStay(in, in.plusDays(1), 1, 7, null));
        assertThrows(IllegalArgumentException.class, () -> HotelSearchService.validateStay(in, in.plusDays(1), 1, 2, List.of(18)));
    }

    @Test
    void searchOrder_dependsOnWhatTheTextNames() {
        // Area: around it first, labelled with its city
        var area = new PlaceMatch(PlaceKind.AREA, "Gachibowli", "Hyderabad", 17.44, 78.35, "p1", "Telangana");
        List<HotelSearchService.Where> a = HotelSearchService.searchOrder("Gachibowli", area);
        assertEquals(17.44, a.get(0).lat());
        assertEquals(HotelSearchService.AREA_RADIUS_METERS, a.get(0).radius());
        assertEquals("Gachibowli, Hyderabad", a.get(0).area());
        assertEquals("Hyderabad", a.get(0).city());

        // Landmark that is also a hotel's name: hotel name first, the street only after
        var road = new PlaceMatch(PlaceKind.LANDMARK, "Novotel Hotel Road", "Hyderabad", 17.47, 78.37, "p2", "Telangana");
        List<HotelSearchService.Where> n = HotelSearchService.searchOrder("Novotel, Hyderabad", road);
        assertEquals("Novotel", n.get(0).hotelName());
        assertEquals("Hyderabad", n.get(0).city());
        assertNotNull(n.get(2).lat());

        // State: the whole state by place id, labelled as a region
        var goa = new PlaceMatch(PlaceKind.STATE, "Goa", null, 15.3, 74.12, "goa-place", "Goa");
        HotelSearchService.Where g = HotelSearchService.searchOrder("Goa", goa).get(0);
        assertEquals("goa-place", g.placeId());
        assertEquals("Goa", g.region());
        assertEquals(List.of("403"), g.pinPrefixes());
        assertNull(g.city());
        assertNull(g.lat());

        // Small town: city search, then around it
        var town = new PlaceMatch(PlaceKind.CITY, "Calangute", "Calangute", 15.54, 73.76, "p3", "Goa");
        List<HotelSearchService.Where> t = HotelSearchService.searchOrder("Calangute", town);
        assertEquals("Calangute", t.get(0).city());
        assertNull(t.get(0).lat());
        assertEquals(15.54, t.get(1).lat());
        assertEquals("Calangute", t.get(1).area());

        // City or unknown: plain city search first
        assertEquals("Goa", HotelSearchService.searchOrder("Goa", null).get(0).city());
        assertNull(HotelSearchService.searchOrder("Goa", null).get(0).hotelName());
    }

    @Test
    void pinPrefixes_matchStateNamesLoosely() {
        assertEquals(List.of("67", "68", "69"), IndianPinCodes.prefixesFor("Keralam"));   // Google's current name
        assertEquals(List.of("67", "68", "69"), IndianPinCodes.prefixesFor("kerala"));
        assertEquals(List.of("17"), IndianPinCodes.prefixesFor("Himachal Pradesh"));
        assertEquals(List.of("18", "19"), IndianPinCodes.prefixesFor("Jammu & Kashmir"));
        assertTrue(IndianPinCodes.prefixesFor("Atlantis").isEmpty());
        assertTrue(IndianPinCodes.prefixesFor(null).isEmpty());

        assertEquals("Kerala", IndianPinCodes.displayName("Keralam"));
        assertEquals("Goa", IndianPinCodes.displayName("Goa"));
        var kerala = new PlaceMatch(PlaceKind.STATE, "Keralam", null, 10.16, 76.64, "pk", "Keralam");
        assertEquals("Kerala", HotelSearchService.searchOrder("Kerala", kerala).get(0).region());
    }

    @Test
    void nameGuesses_readCityBoxTextAsHotelName() {
        List<String[]> g = HotelSearchService.nameGuesses("Taj Krishna, Hyderabad");
        assertEquals(2, g.size());
        assertArrayEquals(new String[]{"Taj Krishna", "Hyderabad"}, g.get(0));
        assertArrayEquals(new String[]{"Taj Krishna, Hyderabad", null}, g.get(1));

        List<String[]> plain = HotelSearchService.nameGuesses("Novotel");
        assertEquals(1, plain.size());
        assertArrayEquals(new String[]{"Novotel", null}, plain.get(0));

        assertTrue(HotelSearchService.nameGuesses("ab").isEmpty());          // too short to match by name
        assertEquals(1, HotelSearchService.nameGuesses("Taj,").size());       // trailing comma: no city part
    }
}
