package com.safar.hotels.supplier;

import com.safar.hotels.config.HotelsProperties;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Indexes every {@link HotelSupplyAdapter} bean by {@link HotelSupplier} and routes calls.
 * Offer ids leave this service as {@code "<SUPPLIER>:<supplier offer id>"} so a booking
 * goes back to the supplier that quoted it.
 */
@Component
@Slf4j
public class HotelSupplierRegistry {

    private final List<HotelSupplyAdapter> adapters;
    private final HotelsProperties props;
    private final Map<HotelSupplier, HotelSupplyAdapter> bySupplier = new EnumMap<>(HotelSupplier.class);

    public HotelSupplierRegistry(List<HotelSupplyAdapter> adapters, HotelsProperties props) {
        this.adapters = adapters;
        this.props = props;
    }

    @PostConstruct
    void init() {
        for (HotelSupplyAdapter a : adapters) {
            if (bySupplier.put(a.supplier(), a) != null) {
                throw new IllegalStateException("Duplicate HotelSupplyAdapter for " + a.supplier());
            }
        }
        List<String> state = adapters.stream()
                .map(a -> a.supplier() + "=" + (a.isActive() ? "ACTIVE" : "off(" + a.inactiveReason() + ")"))
                .toList();
        log.info("Hotel suppliers: {} (master switch hotels.enabled={}, primary={})",
                state, props.isEnabled(), props.getPrimary());
    }

    public HotelSupplyAdapter get(HotelSupplier supplier) {
        HotelSupplyAdapter a = bySupplier.get(supplier);
        if (a == null) throw new IllegalStateException("No adapter registered for supplier " + supplier);
        return a;
    }

    /** Get an adapter that is active right now, else fail with a clear message. */
    public HotelSupplyAdapter requireActive(HotelSupplier supplier) {
        HotelSupplyAdapter a = get(supplier);
        if (!a.isActive()) {
            throw new IllegalStateException("Hotel supplier " + supplier + " is switched off: " + a.inactiveReason());
        }
        return a;
    }

    public List<HotelSupplyAdapter> active() {
        return adapters.stream().filter(HotelSupplyAdapter::isActive).toList();
    }

    public List<HotelSupplyAdapter> all() {
        return List.copyOf(adapters);
    }

    public static String toOfferId(HotelSupplier supplier, String supplierOfferId) {
        return supplier.name() + ":" + supplierOfferId;
    }

    /** Split {@code "LITEAPI:xyz"} into supplier + supplier offer id. */
    public static ParsedOfferId parseOfferId(String offerId) {
        if (offerId == null) throw new IllegalArgumentException("offerId is required");
        int i = offerId.indexOf(':');
        if (i <= 0 || i == offerId.length() - 1) {
            throw new IllegalArgumentException("offerId must look like SUPPLIER:id");
        }
        HotelSupplier s;
        try {
            s = HotelSupplier.valueOf(offerId.substring(0, i).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown hotel supplier in offerId: " + offerId.substring(0, i));
        }
        return new ParsedOfferId(s, offerId.substring(i + 1));
    }

    public record ParsedOfferId(HotelSupplier supplier, String supplierOfferId) {}
}
