package com.safar.services.scheduler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.ChefProfile;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.BookingReminderRepository;
import com.safar.services.repository.ChefProfileRepository;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.PartnerVendorRepository;
import com.safar.services.repository.ServiceListingRepository;
import com.safar.services.service.ResilientKafkaService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static com.safar.services.scheduler.UnpaidBookingExpiryJob.IST;

/**
 * Sends service-booking reminders, each one once. The reminder is recorded before it is sent, so a
 * crash can lose one but never repeats one. The message carries ids and amounts, no phone numbers.
 */
@Component
@Slf4j
public class EventReminderJob {

    static final String TOPIC = "event.booking.reminder";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter MOMENT = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH);

    private final EventBookingRepository events;
    private final EventBookingVendorRepository assignments;
    private final PartnerVendorRepository vendors;
    private final ChefProfileRepository cooks;
    private final BookingReminderRepository reminders;
    private final ServiceListingRepository listings;
    private final ResilientKafkaService kafka;
    private final long paidHours;
    private final boolean enabled;
    private final boolean replyEnabled;
    private final OffsetDateTime since;

    public EventReminderJob(EventBookingRepository events, EventBookingVendorRepository assignments,
                            PartnerVendorRepository vendors, ChefProfileRepository cooks,
                            BookingReminderRepository reminders, ServiceListingRepository listings,
                            ResilientKafkaService kafka,
                            @Value("${services.direct-booking.respond-hours:12}") long paidHours,
                            @Value("${event-reminders.enabled:false}") boolean enabled,
                            @Value("${event-reminders.reply-enabled:false}") boolean replyEnabled,
                            @Value("${event-reminders.since:}") String since) {
        this.events = events;
        this.assignments = assignments;
        this.vendors = vendors;
        this.cooks = cooks;
        this.reminders = reminders;
        this.listings = listings;
        this.kafka = kafka;
        this.paidHours = paidHours;
        this.enabled = enabled;
        this.replyEnabled = replyEnabled;
        this.since = since == null || since.isBlank() ? null : OffsetDateTime.parse(since.trim());
        if (enabled && this.since == null) {
            log.warn("EVENT_REMINDERS_SINCE is not set: only visit, tomorrow and today reminders will be sent");
        }
    }

    @Scheduled(fixedDelayString = "${event-reminders.check-ms:600000}", initialDelay = 180000)
    public void run() {
        if (enabled || replyEnabled) run(ZonedDateTime.now(IST));
    }

    int run(ZonedDateTime now) {
        int sent = 0;
        if (replyEnabled) {
            for (EventBookingVendor a : assignments.findByStatusAndRespondByAfter(VendorAssignmentStatus.ASSIGNED, now.toOffsetDateTime())) {
                EventBooking b = events.findById(a.getEventBookingId()).orElse(null);
                if (b != null) sent += send(b, a, () -> {
                    EventReminderRules.Due reply = EventReminderRules.replyDue(b, a, now, paidHours);
                    return reply == null ? List.of() : List.of(reply);
                });
            }
        }
        if (enabled) {
            for (EventBooking b : events.findForReminders(now.toLocalDate(), now.toLocalDate().plusDays(3),
                    now.toOffsetDateTime().minusHours(24))) {
                sent += send(b, null, () -> EventReminderRules.due(b, now, since));
            }
        }
        if (sent > 0) log.info("Sent {} service-booking reminder(s)", sent);
        return sent;
    }

    /** One bad booking must not stop the others. */
    private int send(EventBooking b, EventBookingVendor known, Supplier<List<EventReminderRules.Due>> rules) {
        int sent = 0;
        try {
            for (EventReminderRules.Due due : rules.get()) {
                EventBookingVendor a = known != null ? known : assignments
                        .findFirstByEventBookingIdAndStatusNot(b.getId(), VendorAssignmentStatus.CANCELLED).orElse(null);
                if (reminders.claim(b.getId(), due.kind().name(), due.forDate()) == 0) continue;
                kafka.send(TOPIC, b.getId().toString(), JSON.writeValueAsString(message(b, a, due)));
                sent++;
            }
        } catch (Exception e) {
            log.warn("Reminder check failed for booking {}: {}", b.getBookingRef(), e.getMessage());
        }
        return sent;
    }

    /** Up to three other live vendors of the same kind, in the same city, free on the day. */
    private List<Map<String, String>> others(EventBooking b, PartnerVendor v) {
        try {
            UUID listingId = v == null || v.getServiceListingId() == null ? b.getServiceListingId() : v.getServiceListingId();
            ServiceListing mine = listingId == null ? null : listings.findById(listingId).orElse(null);
            if (mine == null || b.getEventDate() == null) return List.of();
            String city = b.getCity() != null && !b.getCity().isBlank() ? b.getCity().trim() : mine.getHomeCity();
            if (city == null || city.isBlank()) return List.of();
            return listings.findAllById(listings.findVerifiedIdsAvailableOn(b.getEventDate(), mine.getServiceType(), city)).stream()
                    .filter(l -> !l.getVendorUserId().equals(mine.getVendorUserId())).limit(3)
                    .map(l -> Map.of("name", l.getBusinessName(), "slug", l.getVendorSlug())).toList();
        } catch (Exception e) {
            log.warn("No other vendors to suggest for {}: {}", b.getBookingRef(), e.getMessage());
            return List.of();   // the alert matters more than the suggestions
        }
    }

    private Map<String, Object> message(EventBooking b, EventBookingVendor a, EventReminderRules.Due due) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", due.kind().name());
        m.put("bookingId", b.getId().toString());
        m.put("bookingRef", b.getBookingRef());
        m.put("customerId", b.getCustomerId() == null ? "" : b.getCustomerId().toString());
        m.put("partnerId", "");
        m.put("partnerName", "Your vendor");
        PartnerVendor v = a == null ? null : vendors.findById(a.getVendorId()).orElse(null);
        ChefProfile cook = v != null || b.getChefId() == null ? null : cooks.findById(b.getChefId()).orElse(null);
        if (v != null) {
            if (v.getUserId() != null) m.put("partnerId", v.getUserId().toString());
            if (v.getBusinessName() != null) m.put("partnerName", v.getBusinessName());
        } else if (cook != null) {
            m.put("partnerId", cook.getUserId().toString());
            m.put("partnerName", cook.getName());
            m.put("partnerIsCook", true);
        }
        boolean visit = due.kind() == EventReminderRules.Kind.VISIT;
        m.put("date", visit ? due.forDate().format(DAY) : b.getEventDate() == null ? "" : b.getEventDate().format(DAY));
        m.put("time", visit ? EventReminderRules.visit(b).path("time").asText("")
                : b.getEventTime() == null ? "" : b.getEventTime());
        m.put("locality", b.getLocality() != null && !b.getLocality().isBlank() ? b.getLocality()
                : b.getCity() == null ? "" : b.getCity());
        m.put("deadline", a == null || a.getRespondBy() == null ? ""
                : a.getRespondBy().atZoneSameInstant(IST).format(MOMENT));
        if (due.kind() == EventReminderRules.Kind.REPLY_1 || due.kind() == EventReminderRules.Kind.REPLY_2) {
            boolean paid = b.getStatus() == EventBookingStatus.ADVANCE_PAID;
            m.put("paid", paid);
            // A customer who already paid is given another partner by us, not asked to book again
            if (!paid && due.kind() == EventReminderRules.Kind.REPLY_1) m.put("others", others(b, v));
        }
        m.put("advancePaise", b.getAdvanceAmountPaise() == null ? 0 : b.getAdvanceAmountPaise());
        m.put("depositPaise", b.getDepositPaise() == null ? 0 : b.getDepositPaise());   // part of advancePaise
        m.put("balancePaise", b.getBalanceAmountPaise() == null ? 0 : b.getBalanceAmountPaise());
        return m;
    }
}
