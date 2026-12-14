package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.dto.EmailContext;
import com.safar.notification.service.EmailContextBuilder;
import com.safar.notification.service.EmailTemplateService;
import com.safar.notification.service.InAppNotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.UUID;

/**
 * Partner-hotel bookings (hotel-supply-service: LiteAPI / TBO). Sends the guest a voucher
 * email on {@code hotel.booking.confirmed} and a cancellation email on
 * {@code hotel.booking.cancelled}, plus an in-app notification.
 *
 * A bad or partial event is logged and skipped; it never throws, so it can't block the partition.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class HotelEventConsumer {

    static final String TOPIC_CONFIRMED = "hotel.booking.confirmed";
    static final String TOPIC_CANCELLED = "hotel.booking.cancelled";
    static final String WEB_BASE = "https://bhramankaro.com";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH);

    private final EmailTemplateService emailTemplateService;
    private final InAppNotificationService inAppNotificationService;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = {TOPIC_CONFIRMED, TOPIC_CANCELLED}, groupId = "notification-hotel-group")
    public void onHotelEvent(String message, @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        try {
            JsonNode node = objectMapper.readTree(message);
            switch (topic) {
                case TOPIC_CONFIRMED -> handle(node, true);
                case TOPIC_CANCELLED -> handle(node, false);
                default -> log.warn("Unhandled hotel topic: {}", topic);
            }
        } catch (Exception e) {
            log.error("Error handling hotel event on topic {}: {}", topic, e.getMessage(), e);
        }
    }

    private void handle(JsonNode node, boolean confirmed) {
        String bookingRef = node.path("bookingRef").asText("");
        if (bookingRef.isBlank()) {
            log.warn("Hotel event without bookingRef skipped");
            return;
        }
        EmailContext ctx = buildContext(node, confirmed);
        String email = text(node, "guestEmail");

        if (email != null) {
            try {
                emailTemplateService.sendHtmlEmail(email, subject(ctx, confirmed),
                        confirmed ? "hotel-booking-confirmed" : "hotel-booking-cancelled", ctx);
                log.info("Sent hotel {} email for {}", confirmed ? "confirmation" : "cancellation", bookingRef);
            } catch (Exception e) {
                log.warn("Hotel email for {} failed: {}", bookingRef, e.getMessage());
            }
        } else {
            log.warn("Hotel event {} has no guestEmail; email skipped", bookingRef);
        }

        String userId = text(node, "userId");
        if (userId != null) {
            try {
                inAppNotificationService.create(UUID.fromString(userId),
                        confirmed ? "Hotel booking confirmed" : "Hotel booking cancelled",
                        inAppMessage(ctx, confirmed),
                        confirmed ? "HOTEL_CONFIRMED" : "HOTEL_CANCELLED",
                        ctx.getBookingId(), "HOTEL_BOOKING");
            } catch (Exception e) {
                log.warn("Hotel in-app notification for {} failed: {}", bookingRef, e.getMessage());
            }
        }
    }

    // ── message building (pure, unit-tested) ───────────────────────────────

    static EmailContext buildContext(JsonNode n, boolean confirmed) {
        EmailContext ctx = new EmailContext();
        String guestName = text(n, "guestName");
        ctx.setGuestName(guestName != null ? guestName.split(" ")[0] : "Traveller");
        ctx.setBookingId(n.path("bookingId").asText(""));
        ctx.setBookingRef(n.path("bookingRef").asText(""));
        ctx.setListingTitle(orElse(text(n, "hotelName"), "Your hotel"));
        ctx.setListingCity(text(n, "city"));
        ctx.setHotelRoomName(text(n, "roomName"));
        ctx.setHotelConfirmationCode(text(n, "hotelConfirmationCode"));

        LocalDate in = date(text(n, "checkin"));
        LocalDate out = date(text(n, "checkout"));
        ctx.setCheckIn(in != null ? DATE.format(in) : orElse(text(n, "checkin"), ""));
        ctx.setCheckOut(out != null ? DATE.format(out) : orElse(text(n, "checkout"), ""));
        if (in != null && out != null) ctx.setNights((int) ChronoUnit.DAYS.between(in, out));

        ctx.setRooms(n.path("rooms").asInt(1));
        ctx.setAdults(n.path("adults").asInt(0));
        ctx.setChildren(n.path("children").asInt(0));
        ctx.setTotalAmount(EmailContextBuilder.formatPaiseToRupeesWithSymbol(n.path("sellAmountPaise").asLong(0)));

        if (!confirmed) {
            long refund = n.path("refundAmountPaise").asLong(0);
            ctx.setHotelRefunded(refund > 0);
            ctx.setRefundAmount(refund > 0 ? EmailContextBuilder.formatPaiseToRupeesWithSymbol(refund) : null);
        }
        ctx.setBookingUrl(WEB_BASE + "/hotels/booking/" + ctx.getBookingId());
        return ctx;
    }

    static String subject(EmailContext ctx, boolean confirmed) {
        return confirmed
                ? "Booking confirmed: " + ctx.getListingTitle() + " — " + ctx.getBookingRef()
                : "Booking cancelled: " + ctx.getListingTitle() + " — " + ctx.getBookingRef();
    }

    static String inAppMessage(EmailContext ctx, boolean confirmed) {
        if (confirmed) {
            return ctx.getListingTitle() + ", " + ctx.getCheckIn() + " to " + ctx.getCheckOut()
                    + " is confirmed. Ref: " + ctx.getBookingRef();
        }
        String msg = "Your stay at " + ctx.getListingTitle() + " is cancelled. Ref: " + ctx.getBookingRef();
        return ctx.getHotelRefunded() ? msg + ". Refund of " + ctx.getRefundAmount() + " initiated." : msg + ".";
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        if (v.isMissingNode() || v.isNull()) return null;
        String s = v.asText("").trim();
        return s.isEmpty() || "null".equals(s) ? null : s;
    }

    private static String orElse(String s, String fallback) {
        return s != null ? s : fallback;
    }

    private static LocalDate date(String s) {
        if (s == null) return null;
        try {
            return LocalDate.parse(s.length() >= 10 ? s.substring(0, 10) : s);
        } catch (Exception e) {
            return null;
        }
    }
}
