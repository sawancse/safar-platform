package com.safar.hotels.service;

import com.safar.hotels.config.HotelsProperties;
import com.safar.hotels.entity.MarkupRule;
import com.safar.hotels.repository.MarkupRuleRepository;
import com.safar.hotels.supplier.HotelSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MarkupServiceTest {

    private MarkupRuleRepository repo;
    private HotelsProperties props;
    private MarkupService svc;

    @BeforeEach
    void setUp() {
        repo = mock(MarkupRuleRepository.class);
        props = new HotelsProperties();
        props.getMarkup().setDefaultPercent(BigDecimal.TEN);
        props.getMarkup().setMinPaise(15000);
        svc = new MarkupService(repo, props);
        when(repo.findByActiveTrue()).thenReturn(List.of());
    }

    @Test
    void defaultPercent_roundedUpToRupee() {
        // 10% of ₹5,000.50 = ₹500.05 → sell ₹5,500.55 → rounded up to ₹5,501
        MarkupService.Quote q = svc.quote(HotelSupplier.LITEAPI, "Hyderabad", 3.0, 500050, 0);
        assertEquals(550100, q.sellPaise());
        assertEquals(550100 - 500050, q.markupPaise());
    }

    @Test
    void floorApplies_onCheapRooms() {
        MarkupService.Quote q = svc.quote(HotelSupplier.LITEAPI, null, null, 80000, 0);   // ₹800 room
        assertEquals(80000 + 15000, q.sellPaise());   // 10% = ₹80 < ₹150 floor
    }

    @Test
    void neverBelowSuggestedSellingPrice() {
        MarkupService.Quote q = svc.quote(HotelSupplier.LITEAPI, null, null, 500000, 650000);
        assertEquals(650000, q.sellPaise());
        assertEquals(150000, q.markupPaise());
    }

    @Test
    void mostSpecificRuleWins_thenPriority() {
        MarkupRule anyCity = MarkupRule.builder().percent(BigDecimal.valueOf(8)).fixedPaise(0L).priority(0).active(true).build();
        MarkupRule hyd = MarkupRule.builder().city("Hyderabad").percent(BigDecimal.valueOf(12)).fixedPaise(0L).priority(0).active(true).build();
        MarkupRule hyd5 = MarkupRule.builder().city("hyderabad").minStars(5).percent(BigDecimal.valueOf(15)).fixedPaise(0L).priority(0).active(true).build();
        when(repo.findByActiveTrue()).thenReturn(List.of(anyCity, hyd, hyd5));

        assertEquals(BigDecimal.valueOf(12), svc.bestRule(HotelSupplier.LITEAPI, "Hyderabad", 3.0).orElseThrow().getPercent());
        assertEquals(BigDecimal.valueOf(15), svc.bestRule(HotelSupplier.LITEAPI, "Hyderabad", 5.0).orElseThrow().getPercent());
        assertEquals(BigDecimal.valueOf(8), svc.bestRule(HotelSupplier.LITEAPI, "Pune", 5.0).orElseThrow().getPercent());

        MarkupRule promo = MarkupRule.builder().percent(BigDecimal.valueOf(5)).fixedPaise(0L).priority(10).active(true).build();
        when(repo.findByActiveTrue()).thenReturn(List.of(anyCity, hyd, hyd5, promo));
        svc.invalidate();
        assertEquals(BigDecimal.valueOf(5), svc.bestRule(HotelSupplier.LITEAPI, "Hyderabad", 5.0).orElseThrow().getPercent());
    }

    @Test
    void supplierSpecificRule_onlyForThatSupplier() {
        MarkupRule tbo = MarkupRule.builder().supplier(HotelSupplier.TBO).percent(BigDecimal.valueOf(20)).fixedPaise(0L).priority(0).active(true).build();
        when(repo.findByActiveTrue()).thenReturn(List.of(tbo));
        assertTrue(svc.bestRule(HotelSupplier.LITEAPI, null, null).isEmpty());
        assertTrue(svc.bestRule(HotelSupplier.TBO, null, null).isPresent());
    }

    @Test
    void rejectsNonPositiveNet() {
        assertThrows(IllegalArgumentException.class, () -> svc.quote(HotelSupplier.LITEAPI, null, null, 0, 0));
    }
}
