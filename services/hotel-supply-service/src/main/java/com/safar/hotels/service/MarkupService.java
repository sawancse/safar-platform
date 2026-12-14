package com.safar.hotels.service;

import com.safar.hotels.config.HotelsProperties;
import com.safar.hotels.entity.MarkupRule;
import com.safar.hotels.repository.MarkupRuleRepository;
import com.safar.hotels.supplier.HotelSupplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Turns a supplier NET price into our SELL price.
 * <ol>
 *   <li>markup = net × percent + fixed, from the best matching {@link MarkupRule} or the config default</li>
 *   <li>markup ≥ {@code hotels.markup.min-paise} (floor per booking)</li>
 *   <li>sell ≥ supplier's suggested selling price (LiteAPI forbids public prices below SSP)</li>
 *   <li>sell rounded up to a whole rupee</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
public class MarkupService {

    private static final Duration RULE_CACHE_TTL = Duration.ofSeconds(60);

    private final MarkupRuleRepository ruleRepository;
    private final HotelsProperties props;

    private volatile List<MarkupRule> cachedRules;
    private volatile Instant cachedAt = Instant.EPOCH;

    public record Quote(long netPaise, long markupPaise, long sellPaise) {}

    public Quote quote(HotelSupplier supplier, String city, Double stars, long netPaise, long suggestedSellingPaise) {
        if (netPaise <= 0) throw new IllegalArgumentException("net price must be positive");
        Optional<MarkupRule> rule = bestRule(supplier, city, stars);
        BigDecimal pct = rule.map(MarkupRule::getPercent).orElse(props.getMarkup().getDefaultPercent());
        long fixed = rule.map(MarkupRule::getFixedPaise).orElse(0L);

        long markup = BigDecimal.valueOf(netPaise).multiply(pct)
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).longValueExact() + fixed;
        markup = Math.max(markup, props.getMarkup().getMinPaise());

        long sell = netPaise + markup;
        if (suggestedSellingPaise > sell) sell = suggestedSellingPaise;
        sell = ((sell + 99) / 100) * 100;            // whole rupees, rounded up
        return new Quote(netPaise, sell - netPaise, sell);
    }

    Optional<MarkupRule> bestRule(HotelSupplier supplier, String city, Double stars) {
        return rules().stream()
                .filter(r -> r.getSupplier() == null || r.getSupplier() == supplier)
                .filter(r -> r.getCity() == null || (city != null && r.getCity().equalsIgnoreCase(city.trim())))
                .filter(r -> r.getMinStars() == null || (stars != null && stars >= r.getMinStars()))
                .max(Comparator.<MarkupRule>comparingInt(r -> r.getPriority() == null ? 0 : r.getPriority())
                        .thenComparingInt(MarkupService::specificity));
    }

    private static int specificity(MarkupRule r) {
        return (r.getSupplier() != null ? 1 : 0) + (r.getCity() != null ? 1 : 0) + (r.getMinStars() != null ? 1 : 0);
    }

    private List<MarkupRule> rules() {
        List<MarkupRule> r = cachedRules;
        if (r == null || cachedAt.plus(RULE_CACHE_TTL).isBefore(Instant.now())) {
            r = ruleRepository.findByActiveTrue();
            cachedRules = r;
            cachedAt = Instant.now();
        }
        return r;
    }

    /** Called after admin edits so the change applies at once. */
    public void invalidate() {
        cachedRules = null;
    }
}
