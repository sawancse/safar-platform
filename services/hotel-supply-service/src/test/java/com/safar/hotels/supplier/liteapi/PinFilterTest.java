package com.safar.hotels.supplier.liteapi;

import com.safar.hotels.supplier.liteapi.LiteApiHotelAdapter.HotelPin;
import com.safar.hotels.supplier.model.SupplierModels.SupplierHotelRates;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PinFilterTest {

    private static SupplierHotelRates hotel(String id) {
        return new SupplierHotelRates(id, null, List.of());
    }

    @Test
    void keralaSearch_dropsNeighbourStateHotels_evenWithoutPin() {
        Map<String, HotelPin> pins = Map.of(
                "kochi", new HotelPin("682001", "cochin"),
                "mysoreWithPin", new HotelPin("570010", "mysore"),
                "mysoreNoPin", new HotelPin("", "mysore"),        // Zostel Mysore: no PIN on file
                "remoteNoPin", new HotelPin("", "subrahmanya"),   // city never seen: kept
                "border", new HotelPin("", "kumily"),
                "borderIn", new HotelPin("685509", "kumily"),
                "borderOut", new HotelPin("625582", "kumily"));   // city on both sides: kept
        List<SupplierHotelRates> in = pins.keySet().stream().sorted().map(PinFilterTest::hotel).toList();

        List<String> kept = LiteApiHotelAdapter.filterByPin(in, List.of("67", "68", "69"), pins::get)
                .stream().map(SupplierHotelRates::supplierHotelId).sorted().toList();

        assertEquals(List.of("border", "borderIn", "kochi", "remoteNoPin"), kept);
    }
}
