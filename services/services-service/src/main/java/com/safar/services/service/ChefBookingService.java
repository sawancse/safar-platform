package com.safar.services.service;

import com.safar.services.dto.CreateChefBookingRequest;
import com.safar.services.dto.ModifyChefBookingRequest;
import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.ChefMenu;
import com.safar.services.entity.ChefProfile;
import com.safar.services.entity.enums.ChefBookingStatus;
import com.safar.services.entity.enums.MealType;
import com.safar.services.entity.enums.ServiceType;
import com.safar.services.entity.enums.VerificationStatus;
import com.safar.services.repository.ChefBookingRepository;
import com.safar.services.repository.ChefMenuRepository;
import com.safar.services.repository.ChefProfileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class ChefBookingService {

    private final ChefBookingRepository bookingRepo;
    private final ReviewMediaPolicy reviewMediaPolicy;
    private final ChefProfileRepository chefProfileRepo;
    private final ChefMenuRepository menuRepo;
    private final KafkaTemplate<String, String> kafka;
    private final PaymentClient paymentClient;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHANUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";

    private String generateBookingRef() {
        StringBuilder sb = new StringBuilder("SC-");
        for (int i = 0; i < 8; i++) {
            sb.append(ALPHANUMERIC.charAt(RANDOM.nextInt(ALPHANUMERIC.length())));
        }
        return sb.toString();
    }

    @Transactional
    public ChefBooking createBooking(UUID customerId, CreateChefBookingRequest req) {
        ChefProfile chef = chefProfileRepo.findById(req.chefId())
                .orElseThrow(() -> new IllegalArgumentException("Chef not found"));

        if (!chef.getAvailable()) {
            throw new IllegalArgumentException("Chef is currently not available");
        }
        if (chef.getVerificationStatus() != VerificationStatus.VERIFIED) {
            throw new IllegalArgumentException("Chef is not verified yet");
        }

        int guests = req.guestsCount() != null ? req.guestsCount() : 1;
        int meals = req.numberOfMeals() != null ? req.numberOfMeals() : 1;

        // Calculate total: use menu price if menuId provided, otherwise chef's daily rate
        ServiceType svcType = req.serviceType() != null ? ServiceType.valueOf(req.serviceType()) : ServiceType.DAILY;
        long totalAmountPaise;
        String menuName = null;
        if (req.menuId() != null) {
            ChefMenu menu = menuRepo.findById(req.menuId())
                    .orElseThrow(() -> new IllegalArgumentException("Menu not found"));
            totalAmountPaise = menu.getPricePerPlatePaise() * guests * meals;
            menuName = menu.getName();
        } else {
            if (chef.getDailyRatePaise() == null) {
                throw new IllegalArgumentException("Chef has no daily rate configured");
            }
            // DAILY = flat household day-rate (cook visits and cooks; headcount is informational).
            // Other service types (e.g. EVENT) bill per guest using the daily rate as a per-plate fallback.
            totalAmountPaise = svcType == ServiceType.DAILY
                    ? chef.getDailyRatePaise() * meals
                    : chef.getDailyRatePaise() * guests * meals;
        }

        long platformFeePaise = totalAmountPaise * 15 / 100;
        long chefEarningsPaise = totalAmountPaise - platformFeePaise;

        // 10% advance, 90% balance
        long advanceAmountPaise = Math.max(totalAmountPaise * 10 / 100, 100); // min ₹1
        long balanceAmountPaise = totalAmountPaise - advanceAmountPaise;

        ChefBooking booking = ChefBooking.builder()
                .bookingRef(generateBookingRef())
                .chefId(chef.getId())
                .customerId(customerId)
                .chefName(chef.getName())
                .customerName(req.customerName())
                .serviceType(req.serviceType() != null ? ServiceType.valueOf(req.serviceType()) : ServiceType.DAILY)
                .mealType(req.mealType() != null ? MealType.valueOf(req.mealType()) : null)
                .serviceDate(req.serviceDate())
                .serviceTime(req.serviceTime())
                .guestsCount(guests)
                .numberOfMeals(meals)
                .menuId(req.menuId())
                .menuName(menuName)
                .specialRequests(req.specialRequests())
                .address(req.address())
                .city(req.city())
                .locality(req.locality())
                .pincode(req.pincode())
                .totalAmountPaise(totalAmountPaise)
                .advanceAmountPaise(advanceAmountPaise)
                .balanceAmountPaise(balanceAmountPaise)
                .platformFeePaise(platformFeePaise)
                .chefEarningsPaise(chefEarningsPaise)
                .paymentStatus("UNPAID")
                .status(ChefBookingStatus.PENDING_PAYMENT)
                .appliancesJson(req.appliancesJson())
                .crockeryJson(req.crockeryJson())
                .build();

        ChefBooking saved = bookingRepo.save(booking);
        log.info("Chef booking created: {} ref={} chef={} customer={}", saved.getId(), saved.getBookingRef(), chef.getId(), customerId);

        try {
            kafka.send("chef.booking.created", saved.getId().toString(),
                    buildEventJson(saved, chef));
        } catch (Exception e) {
            log.warn("Failed to send chef.booking.created Kafka event: {}", e.getMessage());
        }

        return saved;
    }

    @Transactional
    public ChefBooking confirmPayment(UUID customerId, UUID bookingId, String razorpayOrderId, String razorpayPaymentId) {
        ChefBooking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));

        if (!booking.getCustomerId().equals(customerId)) {
            throw new IllegalArgumentException("Not authorized to confirm payment for this booking");
        }
        // Already recorded with this payment (e.g. the webhook reconciler got there first).
        if (razorpayPaymentId != null && razorpayPaymentId.trim().equals(booking.getRazorpayPaymentId())) {
            return booking;
        }
        return recordAdvancePayment(booking, razorpayOrderId, razorpayPaymentId);
    }

    /** Records a verified advance payment (checkout callback or webhook reconciler). */
    @Transactional
    public ChefBooking recordAdvancePayment(ChefBooking booking, String razorpayOrderId, String razorpayPaymentId) {
        UUID bookingId = booking.getId();
        if (booking.getStatus() != ChefBookingStatus.PENDING_PAYMENT) {
            throw new IllegalArgumentException("Booking is not awaiting payment");
        }
        if (razorpayOrderId == null || razorpayOrderId.isBlank()
                || razorpayPaymentId == null || razorpayPaymentId.isBlank()) {
            throw new IllegalArgumentException("razorpayOrderId and razorpayPaymentId are required to confirm payment");
        }
        // The ids alone prove nothing. payment-service checks with Razorpay that this is a
        // captured payment for this booking's order covering the advance (and records the
        // payment id, which refunds on cancellation need).
        paymentClient.confirmEventPayment(bookingId, razorpayOrderId.trim(), razorpayPaymentId.trim(),
                booking.getAdvanceAmountPaise() == null ? 0 : booking.getAdvanceAmountPaise());

        booking.setRazorpayOrderId(razorpayOrderId);
        booking.setRazorpayPaymentId(razorpayPaymentId);
        log.info("Chef booking {} advance paid online: razorpayPaymentId={}", bookingId, razorpayPaymentId);
        return advanceReceived(booking);
    }

    /** The advance is in (online or cash): the cook can now accept, and everyone is told. */
    private ChefBooking advanceReceived(ChefBooking booking) {
        booking.setPaymentStatus("ADVANCE_PAID");
        booking.setAdvancePaidPaise(booking.getAdvanceAmountPaise()); // track what was actually paid
        booking.setStatus(ChefBookingStatus.PENDING);

        ChefBooking saved = bookingRepo.save(booking);

        try {
            kafka.send("chef.booking.payment.confirmed", saved.getId().toString(), buildEventJson(saved, null));
        } catch (Exception e) {
            log.warn("Kafka chef.booking.payment.confirmed failed: {}", e.getMessage());
        }

        return saved;
    }

    @Transactional
    public ChefBooking confirmBooking(UUID chefId, UUID bookingId) {
        ChefBooking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));

        ChefProfile chef = chefProfileRepo.findByUserId(chefId)
                .orElseThrow(() -> new IllegalArgumentException("Chef profile not found"));
        chef.ensureNotSuspended();

        if (!booking.getChefId().equals(chef.getId())) {
            throw new IllegalArgumentException("Not authorized to confirm this booking");
        }
        if (booking.getStatus() != ChefBookingStatus.PENDING) {
            throw new IllegalArgumentException("Booking is not in PENDING status");
        }

        booking.setStatus(ChefBookingStatus.CONFIRMED);
        if (booking.getStartJobOtp() == null) {
            booking.setStartJobOtp(String.format("%04d", RANDOM.nextInt(10000)));
        }
        ChefBooking saved = bookingRepo.save(booking);
        log.info("Chef booking confirmed: {}", bookingId);
        try { kafka.send("chef.booking.confirmed", saved.getId().toString(), buildEventJson(saved, chef)); }
        catch (Exception e) { log.warn("Kafka chef.booking.confirmed failed: {}", e.getMessage()); }
        return saved;
    }

    @Transactional
    public ChefBooking cancelBooking(UUID userId, UUID bookingId, String reason) {
        ChefBooking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));

        // Either the customer or the chef (by userId) can cancel
        ChefProfile chefProfile = chefProfileRepo.findByUserId(userId).orElse(null);
        boolean isChef = chefProfile != null && booking.getChefId().equals(chefProfile.getId());
        boolean isCustomer = booking.getCustomerId().equals(userId);

        if (!isChef && !isCustomer) {
            throw new IllegalArgumentException("Not authorized to cancel this booking");
        }
        if (isChef) {
            chefProfile.ensureNotSuspended();
        }
        if (booking.getStatus() == ChefBookingStatus.CANCELLED || booking.getStatus() == ChefBookingStatus.COMPLETED) {
            throw new IllegalArgumentException("Booking cannot be cancelled in current status");
        }

        // Determine refund amount: full advance refund for paid bookings
        boolean hasPaid = "ADVANCE_PAID".equals(booking.getPaymentStatus())
                || "PAID".equals(booking.getPaymentStatus());
        // Only an online payment can be refunded automatically
        long refundPaise = hasPaid && booking.getRazorpayPaymentId() != null && booking.getAdvanceAmountPaise() != null
                ? booking.getAdvanceAmountPaise() : 0;

        booking.setStatus(ChefBookingStatus.CANCELLED);
        booking.setCancellationReason(reason);
        booking.setCancelledAt(OffsetDateTime.now());
        if (refundPaise > 0) {
            booking.setPaymentStatus("REFUND_INITIATED");
        }
        ChefBooking saved = bookingRepo.save(booking);
        log.info("Chef booking cancelled: {} by userId={} refundPaise={}", bookingId, userId, refundPaise);
        alertCashCancelled(saved, userId.equals(saved.getCustomerId()));

        // Send cancellation notification (with refund info)
        try {
            String eventJson = buildCancelEventJson(saved, reason, refundPaise);
            kafka.send("chef.booking.cancelled", saved.getId().toString(), eventJson);
        } catch (Exception e) {
            log.warn("Kafka chef.booking.cancelled failed: {}", e.getMessage());
        }

        // Request refund from payment-service via Kafka
        if (refundPaise > 0 && saved.getRazorpayPaymentId() != null) {
            try {
                String refundJson = String.format(
                        "{\"bookingId\":\"%s\",\"bookingRef\":\"%s\",\"razorpayPaymentId\":\"%s\","
                        + "\"amountPaise\":%d,\"reason\":\"%s\",\"refundType\":\"CHEF_BOOKING\","
                        + "\"customerId\":\"%s\",\"customerName\":\"%s\",\"chefName\":\"%s\"}",
                        saved.getId(), saved.getBookingRef(), saved.getRazorpayPaymentId(),
                        refundPaise, reason != null ? reason : "Booking cancelled",
                        saved.getCustomerId(),
                        saved.getCustomerName() != null ? saved.getCustomerName() : "",
                        saved.getChefName() != null ? saved.getChefName() : "");
                kafka.send("chef.booking.refund.requested", saved.getId().toString(), refundJson);
                log.info("Refund requested for chef booking {}: {} paise", saved.getBookingRef(), refundPaise);
            } catch (Exception e) {
                log.warn("Kafka chef.booking.refund.requested failed: {}", e.getMessage());
            }
        }

        return saved;
    }

    private String buildCancelEventJson(ChefBooking b, String reason, long refundPaise) {
        return String.format(
                "{\"bookingId\":\"%s\",\"bookingRef\":\"%s\",\"chefId\":\"%s\",\"customerId\":\"%s\","
                + "\"chefName\":\"%s\",\"customerName\":\"%s\",\"serviceDate\":\"%s\",\"mealType\":\"%s\","
                + "\"status\":\"%s\",\"totalAmountPaise\":%d,\"advanceAmountPaise\":%d,"
                + "\"balanceAmountPaise\":%d,\"paymentStatus\":\"%s\",\"city\":\"%s\","
                + "\"cancellationReason\":\"%s\",\"refundAmountPaise\":%d}",
                b.getId(), b.getBookingRef(), b.getChefId(), b.getCustomerId(),
                b.getChefName() != null ? b.getChefName() : "",
                b.getCustomerName() != null ? b.getCustomerName() : "",
                b.getServiceDate(), b.getMealType() != null ? b.getMealType() : "",
                b.getStatus(), b.getTotalAmountPaise() != null ? b.getTotalAmountPaise() : 0,
                b.getAdvanceAmountPaise() != null ? b.getAdvanceAmountPaise() : 0,
                b.getBalanceAmountPaise() != null ? b.getBalanceAmountPaise() : 0,
                b.getPaymentStatus() != null ? b.getPaymentStatus() : "UNPAID",
                b.getCity() != null ? b.getCity() : "",
                reason != null ? reason : "", refundPaise);
    }

    @Transactional
    public ChefBooking startJob(UUID chefId, UUID bookingId, String otp) {
        ChefBooking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));

        ChefProfile chef = chefProfileRepo.findByUserId(chefId)
                .orElseThrow(() -> new IllegalArgumentException("Chef profile not found"));
        chef.ensureNotSuspended();

        if (!booking.getChefId().equals(chef.getId())) {
            throw new IllegalArgumentException("Not authorized to start this job");
        }
        // Allow CONFIRMED → IN_PROGRESS, and also let an IN_PROGRESS booking
        // whose jobStartedAt is null (legacy / stuck rows) be recovered via the OTP path.
        boolean recoverableInProgress = booking.getStatus() == ChefBookingStatus.IN_PROGRESS
                && booking.getJobStartedAt() == null;
        if (booking.getStatus() != ChefBookingStatus.CONFIRMED && !recoverableInProgress) {
            throw new IllegalArgumentException("Booking must be CONFIRMED to start job");
        }
        if (booking.getStartJobOtp() == null || !booking.getStartJobOtp().equals(otp)) {
            throw new IllegalArgumentException("Invalid OTP");
        }

        booking.setStatus(ChefBookingStatus.IN_PROGRESS);
        booking.setJobStartedAt(OffsetDateTime.now());
        ChefBooking saved = bookingRepo.save(booking);
        log.info("Chef booking job started: {}", bookingId);
        return saved;
    }

    @Transactional
    public ChefBooking payBalance(UUID customerId, UUID bookingId,
                                   String razorpayOrderId, String razorpayPaymentId) {
        ChefBooking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));

        if (!booking.getCustomerId().equals(customerId)) {
            throw new org.springframework.security.access.AccessDeniedException("Not authorized to pay this booking");
        }
        if (razorpayPaymentId != null && razorpayPaymentId.trim().equals(booking.getBalanceRazorpayPaymentId())) {
            return booking;   // already recorded with this payment
        }
        return recordBalancePayment(booking, razorpayOrderId, razorpayPaymentId);
    }

    /**
     * Admin: the customer paid in cash. {@code all} = everything still due, otherwise only the advance.
     * Never replaces an online payment, and cash is never refunded automatically.
     */
    @Transactional
    public ChefBooking recordCashPayment(UUID adminId, UUID bookingId, boolean all, String note) {
        ChefBooking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        CashPayment.Due due = CashPayment.due(booking, all);
        CashPayment.ensureNoUnrecordedOnlinePayment(paymentClient, bookingId,
                booking.getRazorpayPaymentId(), booking.getBalanceRazorpayPaymentId());

        OffsetDateTime now = OffsetDateTime.now();
        booking.setCashRecordedBy(adminId);
        if (CashPayment.note(note) != null) booking.setCashNote(CashPayment.note(note));
        if (due.advance()) {
            booking.setAdvanceCashAt(now);
            if (booking.getStatus() == ChefBookingStatus.PENDING_PAYMENT) {
                booking = advanceReceived(booking);
            } else {
                booking.setPaymentStatus("ADVANCE_PAID");
                booking.setAdvancePaidPaise(booking.getAdvanceAmountPaise());
            }
        }
        if (due.balance()) {
            booking.setBalanceCashAt(now);
            booking.setBalancePaidAt(now);
            booking.setPaymentStatus("PAID");
        }
        log.info("Cash recorded for {} by admin {}: advance={} balance={}", booking.getBookingRef(), adminId, due.advance(), due.balance());
        return bookingRepo.save(booking);
    }

    /** Tells our team when a cancelled booking was paid in cash. */
    private void alertCashCancelled(ChefBooking b, boolean byCustomer) {
        long cash = CashPayment.paidPaise(b);
        if (cash <= 0) return;
        try {
            kafka.send("event.booking.reminder", b.getId().toString(),
                    CashPayment.cancelledMessage(b.getId(), b.getBookingRef(), cash, byCustomer));
        } catch (Exception e) {
            log.error("Booking {} was cancelled after a cash payment; the team was not told: {}", b.getBookingRef(), e.getMessage());
        }
    }

    /** Records a verified balance payment (checkout callback or webhook reconciler). */
    @Transactional
    public ChefBooking recordBalancePayment(ChefBooking booking, String razorpayOrderId, String razorpayPaymentId) {
        UUID bookingId = booking.getId();
        if (booking.getBalancePaidAt() != null) {
            throw new IllegalArgumentException("Balance already paid");
        }
        if (booking.getStatus() == ChefBookingStatus.CANCELLED) {
            throw new IllegalArgumentException("Cannot pay a cancelled booking");
        }
        if (booking.getStatus() == ChefBookingStatus.PENDING_PAYMENT) {
            throw new IllegalArgumentException("The advance must be paid before the balance");
        }
        // Razorpay handles are mandatory — without them we'd flip
        // balance_paid_at on the customer's say-so. Both come from Razorpay's
        // checkout success callback; a direct API caller skipping payment
        // cannot fabricate them.
        if (razorpayOrderId == null || razorpayOrderId.isBlank()
                || razorpayPaymentId == null || razorpayPaymentId.isBlank()) {
            throw new IllegalArgumentException(
                    "razorpayOrderId and razorpayPaymentId are required to record balance payment");
        }
        // Verified with Razorpay by payment-service (see confirmPayment).
        paymentClient.confirmEventPayment(bookingId, razorpayOrderId.trim(), razorpayPaymentId.trim(),
                booking.getBalanceAmountPaise() == null ? 0 : booking.getBalanceAmountPaise());

        booking.setBalanceRazorpayOrderId(razorpayOrderId);
        booking.setBalanceRazorpayPaymentId(razorpayPaymentId);
        booking.setBalancePaidAt(OffsetDateTime.now());
        booking.setPaymentStatus("PAID");
        ChefBooking saved = bookingRepo.save(booking);
        log.info("Chef booking balance paid: {} razorpayPaymentId={}", bookingId, razorpayPaymentId);
        return saved;
    }

    @Transactional
    public ChefBooking completeBooking(UUID chefId, UUID bookingId) {
        ChefBooking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));

        ChefProfile chef = chefProfileRepo.findByUserId(chefId)
                .orElseThrow(() -> new IllegalArgumentException("Chef profile not found"));
        chef.ensureNotSuspended();

        if (!booking.getChefId().equals(chef.getId())) {
            throw new IllegalArgumentException("Not authorized to complete this booking");
        }
        if (booking.getStatus() != ChefBookingStatus.CONFIRMED && booking.getStatus() != ChefBookingStatus.IN_PROGRESS) {
            throw new IllegalArgumentException("Booking must be CONFIRMED or IN_PROGRESS to complete");
        }

        booking.setStatus(ChefBookingStatus.COMPLETED);
        booking.setCompletedAt(OffsetDateTime.now());

        // Update chef total bookings
        chef.setTotalBookings(chef.getTotalBookings() + 1);
        chefProfileRepo.save(chef);

        ChefBooking saved = bookingRepo.save(booking);
        log.info("Chef booking completed: {}", bookingId);
        try { kafka.send("chef.booking.completed", saved.getId().toString(), buildEventJson(saved, chef)); }
        catch (Exception e) { log.warn("Kafka chef.booking.completed failed: {}", e.getMessage()); }
        return saved;
    }

    @Transactional
    public ChefBooking rateBooking(UUID customerId, UUID bookingId, int rating, String comment,
                                   com.safar.services.dto.ReviewMediaRequest media) {
        ChefBooking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));

        if (!booking.getCustomerId().equals(customerId)) {
            throw new IllegalArgumentException("Not authorized to rate this booking");
        }
        if (booking.getStatus() != ChefBookingStatus.COMPLETED) {
            throw new IllegalArgumentException("Can only rate completed bookings");
        }
        if (booking.getRatingGiven() != null) {
            throw new IllegalArgumentException("Booking already rated");
        }

        booking.setRatingGiven(rating);
        booking.setReviewComment(comment);
        if (media != null) {
            booking.setReviewPhotoUrls(reviewMediaPolicy.photos(customerId, media.photoUrls()));
            booking.setReviewVideoUrls(reviewMediaPolicy.videos(customerId, media.videoUrls()));
        }

        // Update chef's running average rating
        ChefProfile chef = chefProfileRepo.findById(booking.getChefId())
                .orElseThrow(() -> new IllegalArgumentException("Chef not found"));
        double currentTotal = chef.getRating() * chef.getReviewCount();
        int newCount = chef.getReviewCount() + 1;
        double newRating = (currentTotal + rating) / newCount;
        chef.setRating(Math.round(newRating * 10.0) / 10.0);
        chef.setReviewCount(newCount);
        chefProfileRepo.save(chef);

        log.info("Chef booking rated: {} rating={} chef={}", bookingId, rating, booking.getChefId());
        return bookingRepo.save(booking);
    }

    @Transactional
    public ChefBooking modifyBooking(UUID customerId, UUID bookingId, ModifyChefBookingRequest req) {
        ChefBooking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));

        if (!booking.getCustomerId().equals(customerId)) {
            throw new IllegalArgumentException("Not authorized to modify this booking");
        }
        if (booking.getStatus() != ChefBookingStatus.PENDING_PAYMENT && booking.getStatus() != ChefBookingStatus.PENDING) {
            throw new IllegalArgumentException("Booking can only be modified in PENDING_PAYMENT or PENDING status");
        }

        // Apply non-null fields
        if (req.serviceDate() != null) booking.setServiceDate(req.serviceDate());
        if (req.serviceTime() != null) booking.setServiceTime(req.serviceTime());
        if (req.specialRequests() != null) booking.setSpecialRequests(req.specialRequests());
        if (req.address() != null) booking.setAddress(req.address());
        if (req.city() != null) booking.setCity(req.city());
        if (req.locality() != null) booking.setLocality(req.locality());
        if (req.pincode() != null) booking.setPincode(req.pincode());
        if (req.appliancesJson() != null) booking.setAppliancesJson(req.appliancesJson());
        if (req.crockeryJson() != null) booking.setCrockeryJson(req.crockeryJson());

        // If guests/meals/menu changed, recalculate pricing
        boolean recalculate = false;
        if (req.guestsCount() != null) { booking.setGuestsCount(req.guestsCount()); recalculate = true; }
        if (req.numberOfMeals() != null) { booking.setNumberOfMeals(req.numberOfMeals()); recalculate = true; }
        if (req.menuId() != null) { booking.setMenuId(req.menuId()); recalculate = true; }

        if (recalculate) {
            int guests = booking.getGuestsCount() != null ? booking.getGuestsCount() : 1;
            int meals = booking.getNumberOfMeals() != null ? booking.getNumberOfMeals() : 1;

            // Save previous total for audit
            booking.setPreviousTotalPaise(booking.getTotalAmountPaise());

            long totalAmountPaise;
            if (booking.getMenuId() != null) {
                ChefMenu menu = menuRepo.findById(booking.getMenuId())
                        .orElseThrow(() -> new IllegalArgumentException("Menu not found"));
                totalAmountPaise = menu.getPricePerPlatePaise() * guests * meals;
                booking.setMenuName(menu.getName());
            } else {
                ChefProfile chef = chefProfileRepo.findById(booking.getChefId())
                        .orElseThrow(() -> new IllegalArgumentException("Chef not found"));
                totalAmountPaise = booking.getServiceType() == ServiceType.DAILY
                        ? chef.getDailyRatePaise() * meals
                        : chef.getDailyRatePaise() * guests * meals;
            }

            if (booking.getBalancePaidAt() != null && !Long.valueOf(totalAmountPaise).equals(booking.getTotalAmountPaise())) {
                throw new IllegalStateException("This booking is fully paid, so a change that alters the price can't be made here. Please contact us");
            }
            long platformFeePaise = totalAmountPaise * 15 / 100;
            long chefEarningsPaise = totalAmountPaise - platformFeePaise;
            long newAdvanceRequired = Math.max(totalAmountPaise * 10 / 100, 100);

            // What was actually paid so far (immutable on modify)
            long alreadyPaid = booking.getAdvancePaidPaise() != null ? booking.getAdvancePaidPaise() : 0;
            boolean hasPaid = "ADVANCE_PAID".equals(booking.getPaymentStatus())
                    || "PAID".equals(booking.getPaymentStatus())
                    || "FULLY_PAID".equals(booking.getPaymentStatus());

            booking.setTotalAmountPaise(totalAmountPaise);
            booking.setPlatformFeePaise(platformFeePaise);
            booking.setChefEarningsPaise(chefEarningsPaise);
            booking.setAdvanceAmountPaise(newAdvanceRequired);

            if (hasPaid && alreadyPaid > 0) {
                // Compute adjustment: positive = user owes more, negative = overpaid (credit to balance)
                long adjustment = newAdvanceRequired - alreadyPaid;
                booking.setPaymentAdjustmentPaise(adjustment);

                if (adjustment > 0) {
                    // Price increased: user needs to pay the difference
                    booking.setBalanceAmountPaise(totalAmountPaise - alreadyPaid);
                    booking.setPaymentStatus("ADDITIONAL_PAYMENT_REQUIRED");
                    log.info("Booking {} modified: price increased, additional payment required: {} paise",
                            booking.getBookingRef(), adjustment);
                } else if (adjustment < 0) {
                    // Price decreased: advance overpaid, credit the excess to balance
                    // alreadyPaid covers the new advance + some extra → balance is reduced
                    booking.setBalanceAmountPaise(totalAmountPaise - alreadyPaid);
                    booking.setPaymentStatus("ADVANCE_PAID"); // still paid, balance just reduced
                    log.info("Booking {} modified: price decreased, {} paise credit applied to balance",
                            booking.getBookingRef(), Math.abs(adjustment));
                } else {
                    // Same advance needed, just update balance
                    booking.setBalanceAmountPaise(totalAmountPaise - alreadyPaid);
                }
            } else {
                // Not yet paid — standard calculation
                booking.setBalanceAmountPaise(totalAmountPaise - newAdvanceRequired);
            }
        }

        booking.setModifiedAt(OffsetDateTime.now());
        booking.setModificationCount(booking.getModificationCount() != null ? booking.getModificationCount() + 1 : 1);

        ChefBooking saved = bookingRepo.save(booking);
        log.info("Chef booking modified: {} by customer={}", bookingId, customerId);

        try {
            kafka.send("chef.booking.modified", saved.getId().toString(), buildEventJson(saved, null));
        } catch (Exception e) {
            log.warn("Kafka chef.booking.modified failed: {}", e.getMessage());
        }

        return saved;
    }

    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<ChefBooking> adminListAll(org.springframework.data.domain.Pageable pageable) {
        return bookingRepo.findAll(pageable);
    }

    @Transactional
    public ChefBooking adminCancelBooking(UUID bookingId, String reason) {
        ChefBooking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        if (booking.getStatus() == ChefBookingStatus.CANCELLED || booking.getStatus() == ChefBookingStatus.COMPLETED) {
            throw new IllegalArgumentException("Booking cannot be cancelled in current status");
        }

        boolean hasPaid = "ADVANCE_PAID".equals(booking.getPaymentStatus())
                || "PAID".equals(booking.getPaymentStatus());
        // Only an online payment can be refunded automatically
        long refundPaise = hasPaid && booking.getRazorpayPaymentId() != null && booking.getAdvanceAmountPaise() != null
                ? booking.getAdvanceAmountPaise() : 0;

        booking.setStatus(ChefBookingStatus.CANCELLED);
        booking.setCancellationReason(reason != null ? reason : "Cancelled by admin");
        booking.setCancelledAt(OffsetDateTime.now());
        if (refundPaise > 0) {
            booking.setPaymentStatus("REFUND_INITIATED");
        }
        ChefBooking saved = bookingRepo.save(booking);
        log.info("Admin cancelled chef booking: {} refundPaise={}", bookingId, refundPaise);
        alertCashCancelled(saved, false);

        try {
            kafka.send("chef.booking.cancelled", saved.getId().toString(),
                    buildCancelEventJson(saved, saved.getCancellationReason(), refundPaise));
        } catch (Exception e) {
            log.warn("Kafka chef.booking.cancelled failed: {}", e.getMessage());
        }

        if (refundPaise > 0 && saved.getRazorpayPaymentId() != null) {
            try {
                String refundJson = String.format(
                        "{\"bookingId\":\"%s\",\"bookingRef\":\"%s\",\"razorpayPaymentId\":\"%s\","
                        + "\"amountPaise\":%d,\"reason\":\"%s\",\"refundType\":\"CHEF_BOOKING\","
                        + "\"customerId\":\"%s\",\"customerName\":\"%s\",\"chefName\":\"%s\"}",
                        saved.getId(), saved.getBookingRef(), saved.getRazorpayPaymentId(),
                        refundPaise, saved.getCancellationReason(),
                        saved.getCustomerId(),
                        saved.getCustomerName() != null ? saved.getCustomerName() : "",
                        saved.getChefName() != null ? saved.getChefName() : "");
                kafka.send("chef.booking.refund.requested", saved.getId().toString(), refundJson);
            } catch (Exception e) {
                log.warn("Kafka chef.booking.refund.requested failed: {}", e.getMessage());
            }
        }
        return saved;
    }

    @Transactional
    public ChefBooking adminCompleteBooking(UUID bookingId) {
        ChefBooking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        if (booking.getStatus() == ChefBookingStatus.COMPLETED || booking.getStatus() == ChefBookingStatus.CANCELLED) {
            throw new IllegalArgumentException("Booking cannot be completed in current status");
        }
        booking.setStatus(ChefBookingStatus.COMPLETED);
        booking.setCompletedAt(OffsetDateTime.now());
        ChefBooking saved = bookingRepo.save(booking);
        log.info("Admin completed chef booking: {}", bookingId);
        try { kafka.send("chef.booking.completed", saved.getId().toString(), buildEventJson(saved, null)); }
        catch (Exception e) { log.warn("Kafka chef.booking.completed failed: {}", e.getMessage()); }
        return saved;
    }

    @Transactional
    public ChefBooking adminAssignChef(UUID bookingId, UUID chefId) {
        ChefBooking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        ChefProfile chef = chefProfileRepo.findById(chefId)
                .orElseThrow(() -> new IllegalArgumentException("Chef not found"));

        booking.setChefId(chef.getId());
        booking.setChefName(chef.getName());
        log.info("Admin assigned chef {} to booking {}", chefId, bookingId);
        return bookingRepo.save(booking);
    }

    @Transactional(readOnly = true)
    public List<ChefBooking> getMyBookings(UUID customerId) {
        return bookingRepo.findByCustomerId(customerId);
    }

    @Transactional(readOnly = true)
    public List<ChefBooking> getChefBookings(UUID chefId) {
        ChefProfile chef = chefProfileRepo.findByUserId(chefId)
                .orElseThrow(() -> new IllegalArgumentException("Chef profile not found"));
        return bookingRepo.findByChefId(chef.getId());
    }

    @Transactional
    public ChefBooking rebook(UUID customerId, UUID originalBookingId, java.time.LocalDate newDate, String newTime) {
        ChefBooking original = bookingRepo.findById(originalBookingId)
                .orElseThrow(() -> new IllegalArgumentException("Original booking not found"));

        if (!original.getCustomerId().equals(customerId)) {
            throw new IllegalArgumentException("Not authorized to rebook");
        }

        // Create a new booking from the original, same chef/menu/guests/address
        CreateChefBookingRequest req = new CreateChefBookingRequest(
                original.getChefId(),
                original.getServiceType() != null ? original.getServiceType().name() : "DAILY",
                original.getMealType() != null ? original.getMealType().name() : null,
                newDate,
                newTime != null ? newTime : original.getServiceTime(),
                original.getGuestsCount(),
                original.getNumberOfMeals(),
                original.getMenuId(),
                original.getSpecialRequests(),
                original.getAddress(),
                original.getCity(),
                original.getLocality(),
                original.getPincode(),
                original.getCustomerName(),
                null, // phone not stored on booking
                original.getAppliancesJson(),
                original.getCrockeryJson()
        );

        log.info("Rebooking from {} for customer={} newDate={}", originalBookingId, customerId, newDate);
        return createBooking(customerId, req);
    }

    @Transactional(readOnly = true)
    public ChefBooking getBooking(UUID bookingId) {
        return bookingRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));
    }

    private String buildEventJson(ChefBooking b, ChefProfile chef) {
        return String.format(
                "{\"bookingId\":\"%s\",\"bookingRef\":\"%s\",\"chefId\":\"%s\",\"customerId\":\"%s\","
                + "\"chefName\":\"%s\",\"customerName\":\"%s\",\"serviceDate\":\"%s\",\"serviceTime\":\"%s\","
                + "\"mealType\":\"%s\",\"guestsCount\":%d,\"numberOfMeals\":%d,"
                + "\"status\":\"%s\",\"totalAmountPaise\":%d,\"advanceAmountPaise\":%d,"
                + "\"balanceAmountPaise\":%d,\"paymentStatus\":\"%s\","
                + "\"address\":\"%s\",\"locality\":\"%s\",\"city\":\"%s\",\"pincode\":\"%s\"}",
                b.getId(), b.getBookingRef(), b.getChefId(), b.getCustomerId(),
                jsonEscape(b.getChefName() != null ? b.getChefName() : (chef != null ? chef.getName() : "")),
                jsonEscape(b.getCustomerName() != null ? b.getCustomerName() : ""),
                b.getServiceDate(),
                b.getServiceTime() != null ? b.getServiceTime() : "",
                b.getMealType() != null ? b.getMealType() : "",
                b.getGuestsCount() != null ? b.getGuestsCount() : 0,
                b.getNumberOfMeals() != null ? b.getNumberOfMeals() : 1,
                b.getStatus(),
                b.getTotalAmountPaise() != null ? b.getTotalAmountPaise() : 0,
                b.getAdvanceAmountPaise() != null ? b.getAdvanceAmountPaise() : 0,
                b.getBalanceAmountPaise() != null ? b.getBalanceAmountPaise() : 0,
                b.getPaymentStatus() != null ? b.getPaymentStatus() : "UNPAID",
                jsonEscape(b.getAddress() != null ? b.getAddress() : ""),
                jsonEscape(b.getLocality() != null ? b.getLocality() : ""),
                jsonEscape(b.getCity() != null ? b.getCity() : ""),
                jsonEscape(b.getPincode() != null ? b.getPincode() : ""));
    }

    private static String jsonEscape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ");
    }
}
