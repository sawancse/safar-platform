package com.safar.services.scheduler;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.service.EventBookingService;
import com.safar.services.service.PaymentClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * A service booking that the vendor never accepted, or whose advance was never paid, must not
 * stay open past its service time. Once the booking's start time (IST) has passed, it is
 * cancelled as expired. Paid bookings (ADVANCE_PAID and later) are never touched here.
 *
 * Safety: a payment Razorpay captured but we haven't recorded yet (customer closed the
 * browser) is left for {@link com.safar.services.service.PaymentReconciler}; if payment-service
 * can't be asked, the run does nothing.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class UnpaidBookingExpiryJob {

    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final Set<EventBookingStatus> OPEN =
            EnumSet.of(EventBookingStatus.INQUIRY, EventBookingStatus.QUOTED, EventBookingStatus.CONFIRMED);
    /** Bookings whose date is older than this are closed quietly (no customer / vendor message). */
    static final int NOTIFY_WITHIN_DAYS = 2;

    private static final DateTimeFormatter AMPM = new DateTimeFormatterBuilder()
            .parseCaseInsensitive().appendPattern("h:mm[ ]a").toFormatter(Locale.ENGLISH);

    private final EventBookingRepository eventRepo;
    private final EventBookingService eventBookingService;
    private final PaymentClient paymentClient;

    @Scheduled(fixedDelayString = "${services.unpaid-expiry.check-ms:900000}", initialDelay = 300000)
    public void expirePastUnpaid() {
        ZonedDateTime now = ZonedDateTime.now(IST);
        List<EventBooking> due = new ArrayList<>();
        for (EventBooking b : eventRepo.findUnpaidDueBy(OPEN, now.toLocalDate())) {
            if (startPassed(b.getEventDate(), b.getEventTime(), now)) due.add(b);
        }
        if (due.isEmpty()) return;

        Set<UUID> captured = paymentClient.bookingsWithCapturedPayment(due.stream().map(EventBooking::getId).toList());
        if (captured == null) {
            log.warn("Unpaid-booking expiry skipped: payment-service not reachable ({} booking(s) due)", due.size());
            return;
        }
        LocalDate quietBefore = now.toLocalDate().minusDays(NOTIFY_WITHIN_DAYS);
        int closed = 0;
        for (EventBooking b : due) {
            if (captured.contains(b.getId())) {
                log.warn("Booking {} is past its time but has a captured payment not yet recorded: left open", b.getBookingRef());
                continue;
            }
            try {
                if (eventBookingService.expireUnpaid(b.getId(), reasonFor(b.getStatus()),
                        !b.getEventDate().isBefore(quietBefore)) != null) closed++;
            } catch (Exception e) {
                log.warn("Could not expire booking {}: {}", b.getBookingRef(), e.getMessage());
            }
        }
        if (closed > 0) log.info("Expired {} unpaid / unaccepted booking(s) past their service time", closed);
    }

    static String reasonFor(EventBookingStatus status) {
        return switch (status) {
            case INQUIRY -> "Expired: the vendor did not accept before the service time";
            case QUOTED -> "Expired: the quote was not confirmed before the service time";
            default -> "Expired: the advance was not paid before the service time";
        };
    }

    /** True once the service start (date + time, IST) is reached. No or unreadable time = start of the day. */
    static boolean startPassed(LocalDate date, String time, ZonedDateTime now) {
        if (date == null) return false;
        return !now.isBefore(date.atTime(parseTime(time)).atZone(IST));
    }

    static LocalTime parseTime(String time) {
        if (time == null || time.isBlank()) return LocalTime.MIDNIGHT;
        String t = time.trim();
        try { return LocalTime.parse(t.length() == 4 ? "0" + t : t.length() > 5 ? t.substring(0, 5) : t); }
        catch (Exception ignored) { }
        try { return LocalTime.parse(t, AMPM); }
        catch (Exception ignored) { }
        return LocalTime.MIDNIGHT;
    }
}
