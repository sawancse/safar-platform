package com.safar.hotels.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.hotels.entity.HotelBooking;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Best-effort Kafka events. A Kafka outage must never fail or roll back a hotel booking,
 * so every send is fire-and-forget with errors logged.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class HotelEventPublisher {

    public static final String TOPIC_CONFIRMED = "hotel.booking.confirmed";
    public static final String TOPIC_CANCELLED = "hotel.booking.cancelled";

    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper mapper;

    public void confirmed(HotelBooking b) {
        send(TOPIC_CONFIRMED, b);
    }

    public void cancelled(HotelBooking b) {
        send(TOPIC_CANCELLED, b);
    }

    private void send(String topic, HotelBooking b) {
        try {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("bookingId", b.getId());
            e.put("bookingRef", b.getBookingRef());
            e.put("userId", b.getUserId());
            e.put("supplier", b.getSupplier());
            e.put("hotelId", b.getSupplierHotelId());
            e.put("hotelName", b.getHotelName());
            e.put("city", b.getCity());
            e.put("roomName", b.getRoomName());
            e.put("checkin", String.valueOf(b.getCheckin()));
            e.put("checkout", String.valueOf(b.getCheckout()));
            e.put("rooms", b.getRooms());
            e.put("adults", b.getAdults());
            e.put("children", b.getChildren());
            e.put("sellAmountPaise", b.getSellAmountPaise());
            e.put("refundAmountPaise", b.getRefundAmountPaise());
            e.put("hotelConfirmationCode", b.getHotelConfirmationCode());
            e.put("status", b.getStatus());
            // Guest contact for the voucher/cancellation email (holder entered at checkout).
            if (b.getHolderJson() != null) {
                try {
                    var h = mapper.readTree(b.getHolderJson());
                    String name = (h.path("firstName").asText("") + " " + h.path("lastName").asText("")).trim();
                    e.put("guestName", name.isEmpty() ? null : name);
                    e.put("guestEmail", h.path("email").asText(null));
                    e.put("guestPhone", h.path("phone").asText(null));
                } catch (Exception ex) {
                    log.warn("Holder details unreadable for {}: {}", b.getBookingRef(), ex.getMessage());
                }
            }
            kafka.send(topic, b.getId().toString(), mapper.writeValueAsString(e))
                    .whenComplete((r, ex) -> {
                        if (ex != null) log.warn("Kafka {} for {} failed: {}", topic, b.getBookingRef(), ex.getMessage());
                    });
        } catch (Exception ex) {
            log.warn("Kafka {} for {} not sent: {}", topic, b.getBookingRef(), ex.getMessage());
        }
    }
}
