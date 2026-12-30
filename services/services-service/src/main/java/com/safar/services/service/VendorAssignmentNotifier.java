package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.PartnerVendor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Emits vendor.assigned events to Kafka so notification-service can tell the
 * vendor (VendorAssignedConsumer: in-app, email and SMS). Uses the resilient outbox pattern — guaranteed delivery even if
 * Kafka is briefly down.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class VendorAssignmentNotifier {

    private static final String TOPIC_VENDOR_ASSIGNED = "vendor.assigned";

    private final ResilientKafkaService kafka;
    private final ObjectMapper objectMapper;

    public void publishAssigned(EventBookingVendor a, PartnerVendor v, EventBooking b,
                                VendorJobLinkService.JobLink job) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("assignmentId", a.getId().toString());
            payload.put("eventBookingId", a.getEventBookingId().toString());
            payload.put("bookingRef", b.getBookingRef());
            payload.put("vendor", Map.of(
                    "id", v.getId().toString(),
                    "userId", v.getUserId() == null ? "" : v.getUserId().toString(),
                    "businessName", nz(v.getBusinessName()),
                    "ownerName", nz(v.getOwnerName()),
                    "phone", nz(v.getPhone()),
                    "email", nz(v.getEmail()),
                    "whatsapp", nz(v.getWhatsapp() != null ? v.getWhatsapp() : v.getPhone()),
                    "serviceType", v.getServiceType().name()
            ));
            payload.put("customer", Map.of(
                    "name", nz(b.getCustomerName()),
                    "phone", nz(b.getCustomerPhone()),
                    "email", nz(b.getCustomerEmail())
            ));
            payload.put("event", Map.of(
                    "type", nz(b.getEventType()),
                    "date", b.getEventDate() != null ? b.getEventDate().toString() : "",
                    "time", nz(b.getEventTime()),
                    "durationHours", b.getDurationHours() == null ? 0 : b.getDurationHours(),
                    "guestCount", b.getGuestCount() == null ? 0 : b.getGuestCount(),
                    "venueAddress", nz(b.getVenueAddress()),
                    "city", nz(b.getCity()),
                    "specialRequests", nz(b.getSpecialRequests())
            ));
            payload.put("payoutPaise", a.getPayoutPaise() == null ? 0L : a.getPayoutPaise());

            // No link = the job is already closed: notification-service then tells nobody.
            if (job != null) {
                payload.put("jobUrl", job.url());
                payload.put("jobMessage", job.message());
            }

            kafka.send(TOPIC_VENDOR_ASSIGNED, a.getEventBookingId().toString(),
                    objectMapper.writeValueAsString(payload));
            log.info("Published vendor.assigned for booking {} -> vendor {}", b.getBookingRef(), v.getBusinessName());
        } catch (Exception e) {
            log.error("Failed to publish vendor.assigned for assignment {}", a.getId(), e);
        }
    }

    /** Our team has to find someone else: notification-service emails them. */
    public void publishDeclined(PartnerVendor v, EventBooking b, String reason, boolean hadAccepted) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("kind", "VENDOR_DECLINED");
            payload.put("bookingId", b.getId().toString());
            payload.put("bookingRef", nz(b.getBookingRef()));
            payload.put("partnerName", v == null ? "The vendor" : nz(v.getBusinessName()));
            payload.put("partnerPhone", v == null ? "" : nz(v.getPhone()));
            payload.put("date", b.getEventDate() == null ? "" : b.getEventDate().toString());
            payload.put("time", nz(b.getEventTime()));
            payload.put("city", nz(b.getCity()));
            payload.put("reason", reason);
            payload.put("hadAccepted", hadAccepted);
            kafka.send("event.booking.reminder", b.getId().toString(), objectMapper.writeValueAsString(payload));
        } catch (Exception e) {
            log.error("Failed to tell the team that the vendor declined booking {}", b.getBookingRef(), e);
        }
    }

    private String nz(String s) { return s == null ? "" : s; }
}
