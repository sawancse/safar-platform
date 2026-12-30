package com.safar.services.service;

import com.safar.services.dto.CreateChefBookingRequest;
import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.enums.MealType;
import com.safar.services.entity.enums.ServiceType;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import com.safar.services.dto.CreateSubscriptionRequest;
import com.safar.services.entity.ChefProfile;
import com.safar.services.entity.ChefSubscription;
import com.safar.services.repository.ChefProfileRepository;
import com.safar.services.repository.ChefSubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ChefSubscriptionService {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final ChefSubscriptionRepository subscriptionRepo;
    private final ChefProfileRepository chefProfileRepo;

    private final ChefBookingService bookings;

    /**
     * A monthly plan is a one-month cook-at-home booking: the cook's own monthly price, an advance to pay,
     * then the cook's answer, job link and payout. Nothing starts before the payment. The plan's details
     * go into the note, which the cook, the customer and our team all see.
     */
    @Transactional
    public ChefBooking createSubscription(UUID customerId, CreateSubscriptionRequest req) {
        if (req.chefId() == null) throw new IllegalArgumentException("Please choose a cook");
        if (req.startDate() == null || req.startDate().isBefore(LocalDate.now(INDIA))) {
            throw new IllegalArgumentException("Please choose a start date from today on");
        }
        if (req.address() == null || req.address().isBlank()) {
            throw new IllegalArgumentException("Please book the monthly plan on the cook's page: we need your address");
        }
        int meals = req.mealsPerDay() == null ? 1 : req.mealsPerDay();
        String types = req.mealTypes() == null ? "" : req.mealTypes().trim();
        String mealType = Arrays.stream(MealType.values()).map(Enum::name).filter(types::equalsIgnoreCase).findFirst().orElse(null);
        return bookings.createBooking(customerId, new CreateChefBookingRequest(req.chefId(), ServiceType.MONTHLY.name(), mealType,
                req.startDate(), "", req.guestsCount(), meals, null, note(req, meals, mealType == null ? types : ""), req.address(),
                req.city(), req.locality(), req.pincode(), req.customerName(), null, null, null));
    }

    private static String note(CreateSubscriptionRequest r, int meals, String types) {
        String plan = Stream.of(r.plan(), meals + (meals == 1 ? " meal a day" : " meals a day"), r.schedule(), types)
                .filter(x -> x != null && !x.isBlank()).map(String::trim).collect(Collectors.joining(", "));
        return Stream.of("Monthly plan: " + plan,
                        r.dietaryPreferences() == null || r.dietaryPreferences().isBlank() ? null : "Food: " + r.dietaryPreferences().trim(),
                        r.specialRequests() == null || r.specialRequests().isBlank() ? null : r.specialRequests().trim())
                .filter(Objects::nonNull).collect(Collectors.joining(". "));
    }

    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<ChefSubscription> adminListAll(org.springframework.data.domain.Pageable pageable) {
        return subscriptionRepo.findAll(pageable);
    }

    @Transactional(readOnly = true)
    public List<ChefSubscription> getMySubscriptions(UUID customerId) {
        return subscriptionRepo.findByCustomerId(customerId);
    }

    @Transactional(readOnly = true)
    public List<ChefSubscription> getChefSubscriptions(UUID chefId) {
        ChefProfile chef = chefProfileRepo.findByUserId(chefId)
                .orElseThrow(() -> new IllegalArgumentException("Chef profile not found"));
        return subscriptionRepo.findByChefId(chef.getId());
    }

    @Transactional(readOnly = true)
    public ChefSubscription getSubscription(UUID subscriptionId) {
        return subscriptionRepo.findById(subscriptionId)
                .orElseThrow(() -> new IllegalArgumentException("Subscription not found"));
    }
}
