package com.safar.listing.service;

import com.safar.listing.dto.PricingRuleRequest;
import com.safar.listing.dto.PricingRuleResponse;
import com.safar.listing.dto.StayPriceResponse;
import com.safar.listing.entity.Listing;
import com.safar.listing.entity.PricingRule;
import com.safar.listing.entity.RoomType;
import com.safar.listing.repository.ListingRepository;
import com.safar.listing.repository.PricingRuleRepository;
import com.safar.listing.repository.RoomTypeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class PricingRuleService {

    private final PricingRuleRepository pricingRuleRepository;
    private final ListingRepository listingRepository;
    private final RoomTypeRepository roomTypeRepository;

    static final Set<String> RULE_TYPES = Set.of("SEASONAL", "WEEKEND", "LAST_MINUTE", "EARLY_BIRD");
    static final int LAST_MINUTE_DAYS = 3;
    static final int EARLY_BIRD_DAYS = 30;
    static final int MAX_STAY_DAYS = 731;

    @Transactional
    public PricingRuleResponse createRule(UUID listingId, UUID hostId, PricingRuleRequest req) {
        requireOwner(listingId, hostId);
        validate(listingId, req);

        PricingRule rule = PricingRule.builder()
                .listingId(listingId)
                .roomTypeId(req.roomTypeId())
                .name(req.name())
                .ruleType(req.ruleType())
                .fromDate(req.fromDate())
                .toDate(req.toDate())
                .daysOfWeek(req.daysOfWeek())
                .priceAdjustmentType(req.priceAdjustmentType())
                .adjustmentValue(req.adjustmentValue())
                .priority(req.priority() != null ? req.priority() : 0)
                .isActive(req.isActive() != null ? req.isActive() : true)
                .build();

        return toResponse(pricingRuleRepository.save(rule));
    }

    public List<PricingRuleResponse> getRules(UUID listingId) {
        return pricingRuleRepository.findByListingIdOrderByPriorityDesc(listingId)
                .stream().map(this::toResponse).toList();
    }

    @Transactional
    public PricingRuleResponse updateRule(UUID listingId, UUID ruleId, UUID hostId, PricingRuleRequest req) {
        requireOwner(listingId, hostId);
        validate(listingId, req);
        PricingRule rule = pricingRuleRepository.findById(ruleId)
                .orElseThrow(() -> new NoSuchElementException("Pricing rule not found: " + ruleId));

        if (!rule.getListingId().equals(listingId)) {
            throw new IllegalArgumentException("Rule does not belong to this listing");
        }

        rule.setName(req.name());
        rule.setRuleType(req.ruleType());
        rule.setRoomTypeId(req.roomTypeId());
        rule.setFromDate(req.fromDate());
        rule.setToDate(req.toDate());
        rule.setDaysOfWeek(req.daysOfWeek());
        rule.setPriceAdjustmentType(req.priceAdjustmentType());
        rule.setAdjustmentValue(req.adjustmentValue());
        if (req.priority() != null) rule.setPriority(req.priority());
        if (req.isActive() != null) rule.setIsActive(req.isActive());

        return toResponse(pricingRuleRepository.save(rule));
    }

    @Transactional
    public void deleteRule(UUID listingId, UUID ruleId, UUID hostId) {
        requireOwner(listingId, hostId);
        PricingRule rule = pricingRuleRepository.findById(ruleId)
                .orElseThrow(() -> new NoSuchElementException("Pricing rule not found: " + ruleId));

        if (!rule.getListingId().equals(listingId)) {
            throw new IllegalArgumentException("Rule does not belong to this listing");
        }

        pricingRuleRepository.delete(rule);
    }

    /** One-night preview for the host's dashboard. */
    @Transactional(readOnly = true)
    public StayPriceResponse.Price previewNight(UUID listingId, UUID roomTypeId, LocalDate date) {
        StayPriceResponse stay = stayPrice(listingId, date, date.plusDays(1));
        if (roomTypeId == null) return stay.listing();
        StayPriceResponse.Price price = stay.roomTypes().get(roomTypeId);
        if (price == null) throw new IllegalArgumentException("Room type does not belong to this listing");
        return price;
    }

    /**
     * Price of every night from checkIn (inclusive) to checkOut (exclusive), for the listing
     * itself and for each of its room types. Monthly rents are not touched by these rules:
     * callers only use this for nightly and hourly stays.
     */
    @Transactional(readOnly = true)
    public StayPriceResponse stayPrice(UUID listingId, LocalDate checkIn, LocalDate checkOut) {
        long days = ChronoUnit.DAYS.between(checkIn, checkOut);
        if (days < 1) throw new IllegalArgumentException("Check-out must be after check-in");
        if (days > MAX_STAY_DAYS) throw new IllegalArgumentException("Stay is too long");

        Listing listing = listingRepository.findById(listingId)
                .orElseThrow(() -> new NoSuchElementException("Listing not found: " + listingId));
        long listingBase = listing.getBasePricePaise() != null ? listing.getBasePricePaise() : 0L;
        List<PricingRule> rules = pricingRuleRepository.findByListingIdAndIsActiveTrueOrderByPriorityDesc(listingId);
        LocalDate today = LocalDate.now();

        Map<UUID, StayPriceResponse.Price> rooms = new LinkedHashMap<>();
        for (RoomType rt : roomTypeRepository.findByListingIdOrderBySortOrder(listingId)) {
            long base = rt.getBasePricePaise() != null && rt.getBasePricePaise() > 0 ? rt.getBasePricePaise() : listingBase;
            rooms.put(rt.getId(), price(rulesFor(rules, rt.getId()), base, checkIn, checkOut, today));
        }
        return new StayPriceResponse(listingId, checkIn, checkOut,
                price(rulesFor(rules, null), listingBase, checkIn, checkOut, today), rooms);
    }

    /** Rules for this room first, then rules for the whole listing; each group by priority, highest first. */
    private static List<PricingRule> rulesFor(List<PricingRule> byPriority, UUID roomTypeId) {
        List<PricingRule> out = new ArrayList<>();
        if (roomTypeId != null) byPriority.stream().filter(r -> roomTypeId.equals(r.getRoomTypeId())).forEach(out::add);
        byPriority.stream().filter(r -> r.getRoomTypeId() == null).forEach(out::add);
        return out;
    }

    private StayPriceResponse.Price price(List<PricingRule> rules, long base, LocalDate from, LocalDate to, LocalDate today) {
        List<StayPriceResponse.Night> nights = new ArrayList<>();
        long total = 0;
        for (LocalDate d = from; d.isBefore(to); d = d.plusDays(1)) {
            long night = base;
            String ruleName = null;
            for (PricingRule rule : rules) {
                if (!matchesRule(rule, d, today)) continue;
                // Only the first match counts, so rules never stack.
                night = Math.max(0, applyAdjustment(base, rule.getPriceAdjustmentType(), rule.getAdjustmentValue()));
                ruleName = rule.getName();
                break;
            }
            total += night;
            nights.add(new StayPriceResponse.Night(d, night, ruleName));
        }
        return new StayPriceResponse.Price(base, base * nights.size(), total, nights);
    }

    // Rules change what guests pay, so only the listing's host may touch them.
    private void requireOwner(UUID listingId, UUID hostId) {
        Listing listing = listingRepository.findById(listingId)
                .orElseThrow(() -> new NoSuchElementException("Listing not found: " + listingId));
        if (!listing.getHostId().equals(hostId)) {
            throw new IllegalArgumentException("You do not own this listing");
        }
    }

    private void validate(UUID listingId, PricingRuleRequest req) {
        if (!RULE_TYPES.contains(req.ruleType())) throw new IllegalArgumentException("Unknown rule type: " + req.ruleType());
        if ("SEASONAL".equals(req.ruleType())) {
            if (req.fromDate() == null || req.toDate() == null) throw new IllegalArgumentException("Choose the from and to dates");
            if (req.toDate().isBefore(req.fromDate())) throw new IllegalArgumentException("The to date must be on or after the from date");
        }
        if ("WEEKEND".equals(req.ruleType()) && req.daysOfWeek() != null && !req.daysOfWeek().isBlank()) {
            for (String day : req.daysOfWeek().split(",")) {
                try {
                    DayOfWeek.valueOf(day.trim());
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("Unknown day: " + day.trim());
                }
            }
        }
        long v = req.adjustmentValue();
        switch (req.priceAdjustmentType()) {
            case "FIXED_PRICE" -> { if (v < 100) throw new IllegalArgumentException("The fixed price must be at least \u20b91"); }
            case "PERCENT_INCREASE" -> { if (v < 1 || v > 500) throw new IllegalArgumentException("The increase must be between 1% and 500%"); }
            case "PERCENT_DECREASE" -> { if (v < 1 || v > 90) throw new IllegalArgumentException("The decrease must be between 1% and 90%"); }
            default -> throw new IllegalArgumentException("Unknown adjustment type: " + req.priceAdjustmentType());
        }
        if (req.roomTypeId() != null && roomTypeRepository.findById(req.roomTypeId())
                .filter(rt -> listingId.equals(rt.getListingId())).isEmpty()) {
            throw new IllegalArgumentException("Room type does not belong to this listing");
        }
    }

    private boolean matchesRule(PricingRule rule, LocalDate date, LocalDate today) {
        String type = rule.getRuleType();

        switch (type) {
            case "SEASONAL":
                return rule.getFromDate() != null && rule.getToDate() != null
                        && !date.isBefore(rule.getFromDate()) && !date.isAfter(rule.getToDate());

            case "WEEKEND":
                if (rule.getDaysOfWeek() != null && !rule.getDaysOfWeek().isBlank()) {
                    Set<DayOfWeek> dows = Arrays.stream(rule.getDaysOfWeek().split(","))
                            .map(String::trim)
                            .map(DayOfWeek::valueOf)
                            .collect(Collectors.toSet());
                    return dows.contains(date.getDayOfWeek());
                }
                // Default weekend: Saturday and Sunday
                return date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;

            case "LAST_MINUTE":
                long daysUntil = ChronoUnit.DAYS.between(today, date);
                return daysUntil >= 0 && daysUntil <= LAST_MINUTE_DAYS;

            case "EARLY_BIRD":
                long daysAhead = ChronoUnit.DAYS.between(today, date);
                return daysAhead >= EARLY_BIRD_DAYS;

            default:
                log.warn("Unknown pricing rule type: {}", type);
                return false;
        }
    }

    private long applyAdjustment(long basePaise, String adjustmentType, long adjustmentValue) {
        switch (adjustmentType) {
            case "FIXED_PRICE":
                return adjustmentValue;
            case "PERCENT_INCREASE":
                return basePaise + (basePaise * adjustmentValue / 100);
            case "PERCENT_DECREASE":
                return basePaise - (basePaise * adjustmentValue / 100);
            default:
                log.warn("Unknown adjustment type: {}", adjustmentType);
                return basePaise;
        }
    }

    private PricingRuleResponse toResponse(PricingRule r) {
        return new PricingRuleResponse(
                r.getId(), r.getListingId(), r.getRoomTypeId(),
                r.getName(), r.getRuleType(),
                r.getFromDate(), r.getToDate(), r.getDaysOfWeek(),
                r.getPriceAdjustmentType(), r.getAdjustmentValue(),
                r.getPriority(), r.getIsActive(), r.getCreatedAt()
        );
    }
}
