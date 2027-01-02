package com.safar.services.service;

import com.safar.services.repository.EventBookingRepository;
import com.safar.services.service.VendorJobLinkService.JobLinkException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Closes jobs that are done: when the vendor says so on the job link, and by itself for a rental whose
 * return is recorded and whose balance is paid. The vendor's payout stays a separate step for our team.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class JobCompletion {

    private final VendorJobLinkService jobs;
    private final EventBookingService events;
    private final ChefBookingService homeBookings;
    private final EventBookingRepository bookings;

    /** The vendor presses "Job done" on the page that needs no login. */
    public void finish(String token) {
        VendorJobLinkService.Finishable job = jobs.finishable(token);
        if (job.home()) homeBookings.completeFromJobLink(job.bookingId());
        else if (!close(job.bookingId(), "the vendor's job link")) {
            throw new JobLinkException(HttpStatus.NOT_FOUND, "This job link is closed");
        }
    }

    /** Looks at the booking itself, so it doesn't matter whether the return or the payment came last. */
    @Scheduled(fixedDelayString = "${services.rental-close.check-ms:300000}", initialDelay = 120000)
    public void closeFinishedRentals() {
        for (UUID id : bookings.findFinishedRentals(DepositService.AUTO_REFUND_NOTE)) {
            try {
                close(id, "the return and the balance");
            } catch (Exception e) {
                log.warn("Rental {} not closed: {}", id, e.getMessage());
            }
        }
    }

    private boolean close(UUID id, String why) {
        return events.finish(id).map(b -> {
            log.info("Booking {} closed after {}", b.getBookingRef(), why);
            // This message asks for a review: not again when there is one.
            if (b.getRatingGiven() == null) events.publish("event.booking.completed", b);
            return true;
        }).orElse(false);
    }
}
