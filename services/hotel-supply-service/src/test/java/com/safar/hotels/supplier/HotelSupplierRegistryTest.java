package com.safar.hotels.supplier;

import com.safar.hotels.config.HotelsProperties;
import com.safar.hotels.supplier.tbo.TboHotelAdapter;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HotelSupplierRegistryTest {

    @Test
    void parseOfferId_splitsOnFirstColonOnly() {
        var p = HotelSupplierRegistry.parseOfferId("LITEAPI:abc:def==");
        assertEquals(HotelSupplier.LITEAPI, p.supplier());
        assertEquals("abc:def==", p.supplierOfferId());
        assertEquals("TBO:x", HotelSupplierRegistry.toOfferId(HotelSupplier.TBO, "x"));
    }

    @Test
    void parseOfferId_rejectsGarbage() {
        assertThrows(IllegalArgumentException.class, () -> HotelSupplierRegistry.parseOfferId("nocolon"));
        assertThrows(IllegalArgumentException.class, () -> HotelSupplierRegistry.parseOfferId("FOO:1"));
        assertThrows(IllegalArgumentException.class, () -> HotelSupplierRegistry.parseOfferId("LITEAPI:"));
        assertThrows(IllegalArgumentException.class, () -> HotelSupplierRegistry.parseOfferId(null));
    }

    @Test
    void tboStaysOff_evenWhenFlaggedOnWithCreds_untilImplemented() {
        HotelsProperties props = new HotelsProperties();
        props.getTbo().setEnabled(true);
        props.getTbo().setUsername("u");
        props.getTbo().setPassword("p");
        props.getTbo().setBaseUrl("https://example.invalid");
        TboHotelAdapter tbo = new TboHotelAdapter(props);
        assertFalse(tbo.isActive());
        assertEquals("adapter not implemented yet", tbo.inactiveReason());

        HotelSupplierRegistry reg = new HotelSupplierRegistry(List.of(tbo), props);
        assertTrue(reg.active().isEmpty());
        assertThrows(IllegalStateException.class, () -> reg.requireActive(HotelSupplier.TBO));

        props.getTbo().setEnabled(false);
        assertEquals("TBO_HOTEL_ENABLED=false", tbo.inactiveReason());
    }
}
