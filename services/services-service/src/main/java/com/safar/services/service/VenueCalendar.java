package com.safar.services.service;

import com.safar.services.entity.ServiceListingAvailability;
import com.safar.services.repository.ServiceListingAvailabilityRepository;
import com.safar.services.repository.ServiceListingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Venue dates by session. A venue's calendar rows can be whole-day (session NULL, e.g. a
 * blackout) or per session (LUNCH / DINNER / FULL_DAY). A requested session is taken when
 * a BOOKED or BLACKOUT row overlaps it: a whole-day or FULL_DAY row overlaps every session,
 * and a FULL_DAY request overlaps every row on the date.
 *
 * Holds: when the venue accepts a request the session is marked BOOKED with the booking id
 * (so nobody else can take it while the customer pays); cancelling the booking deletes it.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class VenueCalendar {

    private final ServiceListingAvailabilityRepository availabilityRepo;
    private final ServiceListingRepository listingRepo;

    static boolean taken(String status) {
        return "BOOKED".equalsIgnoreCase(status) || "BLACKOUT".equalsIgnoreCase(status);
    }

    /** Does this calendar row stop {@code session} from being booked? */
    static boolean blocks(ServiceListingAvailability row, String session) {
        if (!taken(row.getStatus())) return false;
        String s = row.getSession();
        return s == null || "FULL_DAY".equals(s) || "FULL_DAY".equals(session) || s.equals(session);
    }

    /** Status of one session given the rows on its date: BOOKED, BLACKOUT, HIGH_DEMAND or AVAILABLE. */
    static String statusOf(List<ServiceListingAvailability> rowsOnDate, String session) {
        String best = "AVAILABLE";
        for (ServiceListingAvailability r : rowsOnDate) {
            if (blocks(r, session)) {
                if ("BOOKED".equalsIgnoreCase(r.getStatus())) return "BOOKED";
                best = "BLACKOUT";
            } else if ("HIGH_DEMAND".equalsIgnoreCase(r.getStatus()) && "AVAILABLE".equals(best)
                    && (r.getSession() == null || Objects.equals(r.getSession(), session))) {
                best = "HIGH_DEMAND";
            }
        }
        return best;
    }

    /**
     * Public calendar: for each date in [from, to] that has any calendar row, the status of
     * each session the venue books. Dates left out are fully available.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> view(UUID listingId, List<String> sessions, LocalDate from, LocalDate to) {
        if (to.isBefore(from)) throw new IllegalArgumentException("'to' must be on or after 'from'");
        if (from.plusDays(400).isBefore(to)) throw new IllegalArgumentException("Ask for at most 400 days at a time");
        Map<LocalDate, List<ServiceListingAvailability>> byDate = new TreeMap<>();
        for (ServiceListingAvailability a : availabilityRepo.findByServiceListingIdAndDateBetweenOrderByDate(listingId, from, to)) {
            byDate.computeIfAbsent(a.getDate(), d -> new ArrayList<>()).add(a);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        byDate.forEach((date, rows) -> {
            Map<String, String> s = new LinkedHashMap<>();
            for (String session : sessions) s.put(session, statusOf(rows, session));
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("date", date.toString());
            d.put("sessions", s);
            out.add(d);
        });
        return out;
    }

    /** Throws if the session is taken on that date (ignoring rows held for {@code exceptBookingId}). */
    public void requireFree(UUID listingId, LocalDate date, String session, UUID exceptBookingId) {
        for (ServiceListingAvailability a : availabilityRepo.findByServiceListingIdAndDate(listingId, date)) {
            if (exceptBookingId != null && exceptBookingId.equals(a.getBookingId())) continue;
            if (blocks(a, session)) {
                throw new IllegalStateException("BOOKED".equalsIgnoreCase(a.getStatus())
                        ? VenueRateCard.label(session) + " on " + date + " is already booked — pick another date or session"
                        : "The venue is closed for " + VenueRateCard.label(session).toLowerCase() + " on " + date + " — pick another date or session");
            }
        }
    }

    /**
     * Hold the session for a booking. Locks the listing row first, so two holds on the same
     * venue can't both pass the free check. Idempotent for the same booking.
     */
    @Transactional
    public void hold(UUID listingId, LocalDate date, String session, UUID bookingId) {
        listingRepo.lockById(listingId).orElseThrow(() -> new IllegalArgumentException("Venue not found"));
        boolean mine = availabilityRepo.findByBookingId(bookingId).stream()
                .anyMatch(a -> date.equals(a.getDate()) && Objects.equals(session, a.getSession()));
        if (mine) return;
        requireFree(listingId, date, session, bookingId);
        availabilityRepo.save(ServiceListingAvailability.builder()
                .serviceListingId(listingId)
                .date(date)
                .session(session)
                .status("BOOKED")
                .bookingId(bookingId)
                .notes("Held for booking")
                .build());
        log.info("Venue {} {} {} held for booking {}", listingId, date, session, bookingId);
    }

    /** Free whatever the booking holds (no-op for bookings that hold nothing). */
    @Transactional
    public void release(UUID bookingId) {
        if (bookingId == null) return;
        int n = availabilityRepo.deleteByBookingId(bookingId);
        if (n > 0) log.info("Released {} calendar hold(s) for booking {}", n, bookingId);
    }
}
