package com.safar.listing.service;

import com.safar.listing.dto.PricingRuleRequest;
import com.safar.listing.dto.StayPriceResponse;
import com.safar.listing.entity.Listing;
import com.safar.listing.entity.PricingRule;
import com.safar.listing.entity.RoomType;
import com.safar.listing.repository.ListingRepository;
import com.safar.listing.repository.PricingRuleRepository;
import com.safar.listing.repository.RoomTypeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PricingRuleServiceTest {

    @Mock PricingRuleRepository ruleRepo;
    @Mock ListingRepository listingRepo;
    @Mock RoomTypeRepository roomRepo;
    @InjectMocks PricingRuleService service;

    private final UUID listingId = UUID.randomUUID();
    private final UUID hostId = UUID.randomUUID();
    private final UUID deluxe = UUID.randomUUID();
    /** A Monday 10-16 days ahead: past the last-minute window, inside the early-bird one. */
    private final LocalDate monday = LocalDate.now().plusDays(10).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));

    @BeforeEach
    void setUp() {
        Listing listing = new Listing();
        listing.setId(listingId);
        listing.setHostId(hostId);
        listing.setBasePricePaise(280_000L);
        when(listingRepo.findById(listingId)).thenReturn(Optional.of(listing));
        RoomType rt = RoomType.builder().id(deluxe).listingId(listingId).basePricePaise(400_000L).build();
        when(roomRepo.findByListingIdOrderBySortOrder(listingId)).thenReturn(List.of(rt));
        when(roomRepo.findById(deluxe)).thenReturn(Optional.of(rt));
    }

    /** The repository returns rules highest priority first, so tests pass them in that order. */
    private void rules(PricingRule... rules) {
        when(ruleRepo.findByListingIdAndIsActiveTrueOrderByPriorityDesc(listingId)).thenReturn(List.of(rules));
    }

    private PricingRule.PricingRuleBuilder rule(String name, String type, String adjustment, long value) {
        return PricingRule.builder().listingId(listingId).name(name).ruleType(type)
                .priceAdjustmentType(adjustment).adjustmentValue(value);
    }

    @Test
    void noRulesKeepsBasePrice() {
        rules();
        StayPriceResponse r = service.stayPrice(listingId, monday, monday.plusDays(3));
        assertEquals(840_000, r.listing().totalPaise());
        assertEquals(1_200_000, r.roomTypes().get(deluxe).totalPaise());
        assertNull(r.listing().nights().get(0).ruleName());
    }

    @Test
    void seasonalRuleOnlyTouchesNightsInsideItsDates() {
        rules(rule("New year offer", "SEASONAL", "PERCENT_DECREASE", 5)
                .fromDate(monday.plusDays(1)).toDate(monday.plusDays(2)).build());
        // 4 nights: Mon, Tue*, Wed*, Thu. The check-out day is never charged.
        StayPriceResponse r = service.stayPrice(listingId, monday, monday.plusDays(4));
        assertEquals(280_000 + 266_000 + 266_000 + 280_000, r.listing().totalPaise());
        assertEquals(1_120_000, r.listing().basePaise());
        assertEquals(400_000 + 380_000 + 380_000 + 400_000, r.roomTypes().get(deluxe).totalPaise());
    }

    @Test
    void weekendRuleUsesChosenDays() {
        rules(rule("Weekend", "WEEKEND", "PERCENT_INCREASE", 20).daysOfWeek("FRIDAY,SATURDAY").build());
        StayPriceResponse r = service.stayPrice(listingId, monday, monday.plusDays(7));
        assertEquals(5 * 280_000 + 2 * 336_000, r.listing().totalPaise());
    }

    @Test
    void highestPriorityWinsAndRulesDoNotStack() {
        rules(rule("Peak", "WEEKEND", "FIXED_PRICE", 500_000).daysOfWeek("MONDAY").priority(20).build(),
              rule("Offer", "WEEKEND", "PERCENT_DECREASE", 50).daysOfWeek("MONDAY").priority(10).build());
        assertEquals(500_000, service.previewNight(listingId, null, monday).totalPaise());
    }

    @Test
    void roomRuleBeatsListingRuleAndStaysOnThatRoom() {
        rules(rule("All rooms", "WEEKEND", "PERCENT_INCREASE", 10).daysOfWeek("MONDAY").priority(99).build(),
              rule("Deluxe only", "WEEKEND", "FIXED_PRICE", 450_000).daysOfWeek("MONDAY").roomTypeId(deluxe).priority(1).build());
        assertEquals(450_000, service.previewNight(listingId, deluxe, monday).totalPaise());
        assertEquals(308_000, service.previewNight(listingId, null, monday).totalPaise());
    }

    @Test
    void lastMinuteAndEarlyBirdWindows() {
        rules(rule("Last minute", "LAST_MINUTE", "PERCENT_DECREASE", 10).build(),
              rule("Early", "EARLY_BIRD", "PERCENT_DECREASE", 5).build());
        LocalDate today = LocalDate.now();
        assertEquals(252_000, service.previewNight(listingId, null, today.plusDays(3)).totalPaise());
        assertEquals(280_000, service.previewNight(listingId, null, today.plusDays(4)).totalPaise());
        assertEquals(266_000, service.previewNight(listingId, null, today.plusDays(30)).totalPaise());
    }

    @Test
    void onlyTheHostCanChangeRules() {
        PricingRuleRequest req = new PricingRuleRequest(null, "Free stay", "WEEKEND", null, null, "MONDAY", "PERCENT_DECREASE", 50L, 1, true);
        UUID stranger = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> service.createRule(listingId, stranger, req));
        assertThrows(IllegalArgumentException.class, () -> service.updateRule(listingId, UUID.randomUUID(), stranger, req));
        assertThrows(IllegalArgumentException.class, () -> service.deleteRule(listingId, UUID.randomUUID(), stranger));
        verify(ruleRepo, never()).save(any());
        verify(ruleRepo, never()).delete(any());
    }

    @Test
    void rejectsBadRules() {
        LocalDate d = LocalDate.now();
        assertThrows(IllegalArgumentException.class, () -> service.createRule(listingId, hostId,
                new PricingRuleRequest(null, "Free", "EARLY_BIRD", null, null, null, "PERCENT_DECREASE", 100L, 1, true)));
        assertThrows(IllegalArgumentException.class, () -> service.createRule(listingId, hostId,
                new PricingRuleRequest(null, "Backwards", "SEASONAL", d, d.minusDays(1), null, "PERCENT_DECREASE", 5L, 1, true)));
        assertThrows(IllegalArgumentException.class, () -> service.createRule(listingId, hostId,
                new PricingRuleRequest(UUID.randomUUID(), "Other room", "EARLY_BIRD", null, null, null, "PERCENT_DECREASE", 5L, 1, true)));
    }
}
