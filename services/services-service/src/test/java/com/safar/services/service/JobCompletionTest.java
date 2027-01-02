package com.safar.services.service;

import com.safar.services.entity.EventBooking;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.service.VendorJobLinkService.Finishable;
import com.safar.services.service.VendorJobLinkService.JobLinkException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Jobs close from the vendor's link, and rentals by themselves. */
class JobCompletionTest {

    private final VendorJobLinkService links = mock(VendorJobLinkService.class);
    private final EventBookingService events = mock(EventBookingService.class);
    private final ChefBookingService home = mock(ChefBookingService.class);
    private final EventBookingRepository bookings = mock(EventBookingRepository.class);
    private final JobCompletion completion = new JobCompletion(links, events, home, bookings);
    private final EventBooking a = booking(), b = booking();

    private static EventBooking booking() {
        EventBooking e = new EventBooking();
        e.setId(UUID.randomUUID());
        e.setBookingRef("SE-1");
        return e;
    }

    @Test
    void theVendorClosesTheJobOnce_andTheCustomerIsTold() {
        when(links.finishable("t")).thenReturn(new Finishable(a.getId(), false));
        when(events.finish(a.getId())).thenReturn(Optional.of(a), Optional.empty());
        completion.finish("t");
        assertThatThrownBy(() -> completion.finish("t")).isInstanceOf(JobLinkException.class);
        verify(events, times(1)).publish("event.booking.completed", a);
        verifyNoInteractions(home);
    }

    @Test
    void oneRentalThatFailsDoesntStopTheNext_andAReviewIsNotAskedTwice() {
        EventBooking rated = booking();
        rated.setRatingGiven(5);
        when(bookings.findFinishedRentals(DepositService.AUTO_REFUND_NOTE)).thenReturn(List.of(a.getId(), b.getId(), rated.getId()));
        when(events.finish(a.getId())).thenThrow(new IllegalStateException("database"));
        when(events.finish(b.getId())).thenReturn(Optional.of(b));
        when(events.finish(rated.getId())).thenReturn(Optional.of(rated));
        completion.closeFinishedRentals();
        verify(events).publish("event.booking.completed", b);
        verify(events, times(1)).publish(any(), any());
    }
}
