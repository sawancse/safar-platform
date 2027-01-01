package com.safar.booking.service;

import com.safar.booking.entity.Booking;
import com.safar.booking.entity.BookingRefund;
import com.safar.booking.entity.enums.BookingStatus;
import com.safar.booking.repository.BookingRefundRepository;
import com.safar.booking.repository.BookingRepository;
import com.safar.booking.service.StayCancellation.By;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StayCancellationTest {

    static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 24, 12, 0);

    private static Booking stay(int hoursLeft) {
        return Booking.builder().id(UUID.randomUUID()).guestId(UUID.randomUUID()).bookingRef("SAF-BKG-X")
                .status(BookingStatus.CONFIRMED).checkIn(NOW.plusHours(hoursLeft)).totalAmountPaise(300_000L).build();
    }

    private static Integer percent(int hoursLeft, By by, String policy) {
        return StayCancellation.refund(stay(hoursLeft), by, NOW, () -> policy).percent();
    }

    @Test
    void guest_byThePolicyShownWhenBooking() {
        int[] hours = {72, 48, 30, 24, 23, 1};
        Integer[] free = {100, 50, 50, 50, 50, 50}, moderate = {100, 50, 50, 50, 0, 0}, strict = {50, 0, 0, 0, 0, 0};
        for (int i = 0; i < hours.length; i++) {
            assertThat(percent(hours[i], By.GUEST, "FREE")).as("FREE %d", hours[i]).isEqualTo(free[i]);
            assertThat(percent(hours[i], By.GUEST, "MODERATE")).as("MODERATE %d", hours[i]).isEqualTo(moderate[i]);
            assertThat(percent(hours[i], By.GUEST, "STRICT")).as("STRICT %d", hours[i]).isEqualTo(strict[i]);
        }
    }

    @Test
    void hostOrAdmin_everythingBack_untilTheStayBegins() {
        assertThat(percent(1, By.HOST, null)).isEqualTo(100);
        assertThat(percent(1, By.ADMIN, null)).isEqualTo(100);
        for (By by : By.values()) assertThat(percent(0, by, "FREE")).isNull();
        for (By by : By.values()) assertThat(percent(-50, by, "FREE")).isNull();
    }

    @Test
    void nonRefundablePrice_andUnknownPolicy() {
        Booking b = stay(100);
        b.setNonRefundable(true);
        assertThat(StayCancellation.refund(b, By.GUEST, NOW, () -> "FREE").percent()).isZero();
        assertThat(StayCancellation.refund(b, By.HOST, NOW, () -> "FREE").percent()).isEqualTo(100);
        assertThatThrownBy(() -> percent(100, By.GUEST, null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void refundIsRequestedOnce_recordedOnce_andRetriedAFewTimes() {
        BookingRefundRepository repo = mock(BookingRefundRepository.class);
        BookingRepository bookings = mock(BookingRepository.class);
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        StayRefundService service = new StayRefundService(repo, bookings, kafka);
        Booking b = stay(100);
        BookingRefund[] row = new BookingRefund[1];
        when(repo.save(any())).thenAnswer(i -> row[0] = i.getArgument(0));
        when(repo.findByBookingId(b.getId())).thenAnswer(i -> Optional.ofNullable(row[0]));
        when(repo.findByStatusIn(any())).thenAnswer(i -> ((List<?>) i.getArgument(0)).contains(row[0].getStatus()) ? List.of(row[0]) : List.of());
        when(bookings.findById(b.getId())).thenReturn(Optional.of(b));

        service.onCancelled(b, new StayCancellation.Refund(null, "began"));
        assertThat(row[0]).isNull();
        service.onCancelled(b, new StayCancellation.Refund(50, "rule"));
        service.onCancelled(b, new StayCancellation.Refund(100, "again"));
        verify(kafka, times(1)).send(eq("booking.refund.requested"), eq(b.getId().toString()), contains("\"percent\":50"));

        String failed = "{\"bookingId\":\"" + b.getId() + "\",\"status\":\"FAILED\",\"error\":\"down\"}";
        for (int i = 0; i < 6; i++) {
            service.onRefundResult(failed);
            row[0].setRequestedAt(OffsetDateTime.now().minusHours(1));
            service.sweep();
        }
        assertThat(row[0].getAttempts()).isEqualTo(3);
        // the team hears about the first failure once, not about the second
        verify(kafka, times(1)).send(eq("refund.failed"), anyString(), contains("\"tries\":1,\"willRetry\":true"));
        verify(kafka, never()).send(eq("refund.failed"), anyString(), contains("\"tries\":2"));
        verify(kafka, atLeastOnce()).send(eq("refund.failed"), anyString(), contains("\"tries\":3,\"willRetry\":false"));

        String ok = "{\"bookingId\":\"" + b.getId() + "\",\"status\":\"PROCESSED\",\"amountPaise\":150000}";
        service.onRefundResult(ok);
        service.onRefundResult(ok);
        service.onRefundResult(failed);
        assertThat(row[0].getStatus()).isEqualTo("PROCESSED");
        assertThat(row[0].getRefundedPaise()).isEqualTo(150_000L);
        verify(kafka, times(1)).send(eq("booking.refund.completed"), anyString(), contains("150000"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void paidAfterCancelling_isAskedForBySweep_andOnlyTheNewMoneyIsAnnounced() {
        BookingRefundRepository repo = mock(BookingRefundRepository.class);
        BookingRepository bookings = mock(BookingRepository.class);
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        StayRefundService service = new StayRefundService(repo, bookings, kafka);
        Booking b = stay(100);
        b.setCancelledAt(OffsetDateTime.now().minusHours(2));
        BookingRefund[] row = new BookingRefund[1];
        when(repo.save(any())).thenAnswer(i -> row[0] = i.getArgument(0));
        when(repo.findByBookingId(b.getId())).thenAnswer(i -> Optional.ofNullable(row[0]));
        when(repo.findByStatusIn(any())).thenAnswer(i -> List.of(row[0]));
        when(bookings.findById(b.getId())).thenReturn(Optional.of(b));
        String answer = "{\"bookingId\":\"" + b.getId() + "\",\"status\":\"%s\",\"amountPaise\":%d}";

        service.onCancelled(b, new StayCancellation.Refund(50, "rule"));
        service.onRefundResult(answer.formatted("PROCESSED", 100));
        service.onPaidAfterCancel(b);
        service.onRefundResult(answer.formatted("NOTHING_DUE", 0));   // stale answer must not close it
        assertThat(row[0].getStatus()).isEqualTo("REQUESTED");
        row[0].setRequestedAt(OffsetDateTime.now().minusHours(1));
        service.sweep();
        verify(kafka, times(2)).send(eq("booking.refund.requested"), anyString(), contains("\"cancelledAt\""));
        service.onRefundResult(answer.formatted("PROCESSED", 350));
        verify(kafka).send(eq("booking.refund.completed"), anyString(), contains("\"amountPaise\":250"));

        service.onPaidAfterCancel(b);   // repeated webhook: nothing new, nobody is told again
        row[0].setRequestedAt(OffsetDateTime.now().minusHours(1));
        service.sweep();
        service.onRefundResult(answer.formatted("PROCESSED", 350));
        verify(kafka, times(2)).send(eq("booking.refund.completed"), anyString(), anyString());
    }
}
