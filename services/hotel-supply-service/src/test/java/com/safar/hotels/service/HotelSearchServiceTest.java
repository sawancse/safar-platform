package com.safar.hotels.service;

import com.safar.hotels.supplier.model.SupplierModels.Occupancy;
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
