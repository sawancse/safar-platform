package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.ChefProfile;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.ChefBookingStatus;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.ServiceType;
import com.safar.services.repository.ChefBookingRepository;
import com.safar.services.repository.ChefProfileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Cook-at-home bookings as vendor jobs. The job link, reminders and payout are written for event
 * bookings, so they get a read-only copy in that shape; every change is made here, on the real booking.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class CookHomeJobs {

    private static final SecureRandom RANDOM = new SecureRandom();
    static final int MONTH_HOURS = 30 * 24;
    /** A one-month booking can be closed from this many days after its first day. */
    static final int MONTH_DONE_AFTER_DAYS = 27;

    private final ChefBookingRepository bookings;
    private final ChefProfileRepository cooks;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;
    private final UserClient users;

    @Transactional(readOnly = true)
    public Optional<EventBooking> asEvent(UUID bookingId) {
        return bookings.findById(bookingId).map(CookHomeJobs::asEvent);
    }

    /** A copy, never saved. Waiting for the cook's answer = QUOTED: no location sharing or start before the yes. */
    static EventBooking asEvent(ChefBooking b) {
        EventBooking e = new EventBooking();
        e.setId(b.getId());
        e.setBookingRef(b.getBookingRef());
        e.setChefId(b.getChefId());
        e.setChefName(b.getChefName());
        e.setCustomerId(b.getCustomerId());
        e.setCustomerName(b.getCustomerName());
        e.setEventType(b.getServiceType() == ServiceType.MONTHLY ? "MONTHLY_COOK"
                : b.getMealType() == null ? "AT_HOME" : b.getMealType().name());
        e.setEventDate(b.getServiceDate());
        e.setEventTime(b.getServiceTime());
        if (b.getServiceType() == ServiceType.MONTHLY) e.setDurationHours(MONTH_HOURS);   // the link stays open all month
        e.setGuestCount(b.getGuestsCount());
        e.setVenueAddress(b.getAddress());
        e.setCity(b.getCity());
        e.setLocality(b.getLocality());
        e.setPincode(b.getPincode());
        e.setSpecialRequests(b.getSpecialRequests());
        e.setTotalAmountPaise(b.getTotalAmountPaise());
        e.setPlatformFeePaise(b.getPlatformFeePaise());
        e.setChefEarningsPaise(b.getChefEarningsPaise());
        e.setStandardCommissionPct(b.getStandardCommissionPct());
        e.setAdvanceRazorpayPaymentId(b.getRazorpayPaymentId());
        e.setBalanceRazorpayPaymentId(b.getBalanceRazorpayPaymentId());
        e.setAdvanceCashAt(b.getAdvanceCashAt());
        e.setBalanceCashAt(b.getBalanceCashAt());
        e.setStartJobOtp(b.getStartJobOtp());
        e.setJobStartedAt(b.getJobStartedAt());
        e.setChefLat(b.getChefLat());
        e.setChefLng(b.getChefLng());
        e.setLocationUpdatedAt(b.getLocationUpdatedAt());
        e.setCompletedAt(b.getCompletedAt());
        e.setStatus(switch (b.getStatus()) {
            case PENDING_PAYMENT -> EventBookingStatus.INQUIRY;
            case PENDING -> EventBookingStatus.QUOTED;
            case CONFIRMED -> EventBookingStatus.CONFIRMED;
            case IN_PROGRESS -> EventBookingStatus.IN_PROGRESS;
            case COMPLETED -> EventBookingStatus.COMPLETED;
            case CANCELLED, NO_SHOW -> EventBookingStatus.CANCELLED;
        });
        return e;
    }

    /** Cook-at-home bookings don't store the number; it is the one the customer logs in with. */
    String customerPhone(UUID customerId) {
        UserClient.UserInfo u = users.getUser(customerId);
        return u != null && u.hasPhone() ? u.phone() : null;
    }

    /** The cook said yes. The customer gets a start code and is told. Does nothing for other bookings. */
    @Transactional
    public void accepted(UUID bookingId) {
        ChefBooking b = bookings.findById(bookingId).orElse(null);
        if (b == null || b.getStatus() != ChefBookingStatus.PENDING) return;
        b.setStatus(ChefBookingStatus.CONFIRMED);
        if (b.getStartJobOtp() == null) b.setStartJobOtp(String.format("%04d", RANDOM.nextInt(10000)));
        bookings.save(b);
        log.info("Cook booking {} accepted", b.getBookingRef());
        send("chef.booking.confirmed", b);
    }

    /** The cook is off the job. The booking waits for another cook; the customer's payment stays. */
    @Transactional
    public void release(UUID bookingId) {
        ChefBooking b = bookings.findById(bookingId).orElse(null);
        if (b == null || b.getStatus() == ChefBookingStatus.COMPLETED || b.getStatus() == ChefBookingStatus.CANCELLED) return;
        if (b.getJobStartedAt() != null) throw new IllegalStateException("The cook has already started this job");
        b.setChefId(null);
        b.setChefName(null);
        clearCook(b);
        bookings.save(b);
    }

    /** Back to waiting for a cook's answer, without the previous cook's place on the map or start code. */
    static void clearCook(ChefBooking b) {
        if (b.getStatus() == ChefBookingStatus.CONFIRMED || b.getStatus() == ChefBookingStatus.IN_PROGRESS) {
            b.setStatus(ChefBookingStatus.PENDING);
        }
        b.setStartJobOtp(null);
        b.setChefLat(null);
        b.setChefLng(null);
        b.setEtaMinutes(null);
        b.setLocationUpdatedAt(null);
        b.setReminderSent(false);
    }

    @Transactional
    public void location(UUID bookingId, double lat, double lng) {
        bookings.findById(bookingId).ifPresent(b -> {
            b.setChefLat(lat);
            b.setChefLng(lng);
            b.setEtaMinutes(null);
            b.setLocationUpdatedAt(OffsetDateTime.now());
            bookings.save(b);
        });
    }

    @Transactional
    public void started(UUID bookingId) {
        bookings.findById(bookingId).ifPresent(b -> {
            b.setStatus(ChefBookingStatus.IN_PROGRESS);
            b.setJobStartedAt(OffsetDateTime.now());
            bookings.save(b);
        });
    }

    // ── Messages ──────────────────────────────────────────────

    public void expired(ChefBooking b) {
        send("chef.booking.cancelled", b, b.getCancellationReason(), 0);
    }

    public void remind(ChefBooking b) {
        send("chef.booking.reminder", b);
    }

    void send(String topic, ChefBooking b) {
        send(topic, b, null, 0);
    }

    void send(String topic, ChefBooking b, String reason, long refundPaise) {
        try {
            kafka.send(topic, b.getId().toString(), eventJson(b, reason, refundPaise));
        } catch (Exception e) {
            log.warn("Kafka {} failed for {}: {}", topic, b.getBookingRef(), e.getMessage());
        }
    }

    /** {@code chefId} is the cook's page. {@code chefUserId} is the account to tell, and only once the customer has paid. */
    String eventJson(ChefBooking b, String reason, long refundPaise) throws com.fasterxml.jackson.core.JsonProcessingException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bookingId", b.getId());
        m.put("bookingRef", b.getBookingRef());
        m.put("chefId", b.getChefId());
        if (b.getChefId() != null && b.getPaymentStatus() != null && !"UNPAID".equals(b.getPaymentStatus())) {
            m.put("chefUserId", cooks.findById(b.getChefId()).map(ChefProfile::getUserId).orElse(null));
        }
        m.put("customerId", b.getCustomerId());
        m.put("chefName", b.getChefName() == null ? "your cook" : b.getChefName());
        m.put("customerName", nz(b.getCustomerName()));
        m.put("serviceDate", b.getServiceDate() == null ? "" : b.getServiceDate().toString());
        m.put("serviceTime", nz(b.getServiceTime()));
        m.put("mealType", b.getServiceType() == ServiceType.MONTHLY ? "one month" : b.getMealType() == null ? "cooking at home" : b.getMealType().name());
        m.put("guestsCount", b.getGuestsCount() == null ? 0 : b.getGuestsCount());
        m.put("numberOfMeals", b.getNumberOfMeals() == null ? 1 : b.getNumberOfMeals());
        m.put("status", b.getStatus().name());
        m.put("totalAmountPaise", zero(b.getTotalAmountPaise()));
        m.put("chefEarningsPaise", zero(b.getChefEarningsPaise()));
        m.put("advanceAmountPaise", zero(b.getAdvanceAmountPaise()));
        m.put("balanceAmountPaise", zero(b.getBalanceAmountPaise()));
        m.put("paymentStatus", b.getPaymentStatus() == null ? "UNPAID" : b.getPaymentStatus());
        m.put("address", nz(b.getAddress()));
        m.put("locality", nz(b.getLocality()));
        m.put("city", nz(b.getCity()));
        m.put("pincode", nz(b.getPincode()));
        if (reason != null) m.put("cancellationReason", reason);
        if (refundPaise > 0) m.put("refundAmountPaise", refundPaise);
        return json.writeValueAsString(m);
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static long zero(Long v) { return v == null ? 0 : v; }
}
