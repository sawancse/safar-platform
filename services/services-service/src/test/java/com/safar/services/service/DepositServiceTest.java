package com.safar.services.service;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.ServiceItem;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DepositServiceTest {

    @Mock EventBookingRepository eventRepo;
    @Mock EventBookingVendorRepository assignmentRepo;
    @Mock KafkaTemplate<String, String> kafka;
    @Mock EventBookingService eventBookingService;
    @InjectMocks DepositService service;

    final UUID listingId = UUID.randomUUID();
    EventBooking booking;
    EventBookingVendor assignment;

    @BeforeEach
    void setUp() {
        booking = EventBooking.builder().id(UUID.randomUUID()).bookingRef("SF-TEST0001")
                .serviceListingId(listingId).status(EventBookingStatus.ADVANCE_PAID)
                .eventDate(LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(1))
                .menuDescription("{\"endDate\":\"" + LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(1) + "\"}")
                .depositPaise(500000L).depositStatus(DepositService.HELD)
                .advanceRazorpayPaymentId("pay_1").advanceRazorpayOrderId("order_1")
                .chefEarningsPaise(900000L).build();
        when(eventRepo.findById(booking.getId())).thenReturn(Optional.of(booking));
        when(eventRepo.moveDeposit(any(), any(), any())).thenReturn(1);
        when(eventRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        assignment = EventBookingVendor.builder().id(UUID.randomUUID()).eventBookingId(booking.getId())
                .status(VendorAssignmentStatus.CONFIRMED).payoutPaise(900000L).build();
        when(assignmentRepo.findByEventBookingIdOrderByCreatedAtDesc(booking.getId())).thenReturn(List.of(assignment));
    }

    @Test
    void depositIsItemDepositTimesQuantity() {
        UUID grill = UUID.randomUUID(), knives = UUID.randomUUID(), plates = UUID.randomUUID();
        Map<UUID, ServiceItem> items = Map.of(
                grill, ServiceItem.builder().id(grill).title("Grill").depositPaise(200000L).build(),
                knives, ServiceItem.builder().id(knives).title("Knives").depositPaise(30000L).build(),
                plates, ServiceItem.builder().id(plates).title("Plates").build());
        Map<UUID, Integer> req = new LinkedHashMap<>();
        req.put(grill, 2); req.put(knives, 1); req.put(plates, 40);
        DepositService.Deposit d = DepositService.compute(req, items);
        assertEquals(430000L, d.totalPaise());
        assertEquals(2, d.lines().size());
        assertEquals(DepositService.Deposit.NONE, DepositService.compute(Map.of(plates, 3), items));
    }

    @Test
    void vendorKeepsPartAndTheRestIsRefunded() {
        EventBooking b = claimAndSettle(150000L);
        assertEquals(DepositService.REFUND_REQUESTED, b.getDepositStatus());
        assertEquals(150000L, b.getDepositKeptPaise());
        assertEquals(350000L, b.getDepositRefundPaise());
        assertEquals(1050000L, b.getChefEarningsPaise());          // kept amount goes to the vendor
        assertEquals(1050000L, assignment.getPayoutPaise());
        verify(kafka).send(eq("event.booking.refund.requested"), eq(booking.getId().toString()),
                argThat(json -> json.contains("\"amountPaise\":350000") && json.contains("DEPOSIT_REFUND") && json.contains("pay_1")));
    }

    @Test
    void returnWithNothingKeptRefundsEverything() {
        EventBooking b = service.returnedFine(booking);
        assertEquals(500000L, b.getDepositRefundPaise());
        assertEquals(900000L, b.getChefEarningsPaise());
    }

    @Test
    void keepingAllNeedsNoRefund() {
        EventBooking b = claimAndSettle(500000L);
        assertEquals(DepositService.KEPT, b.getDepositStatus());
        verify(kafka, never()).send(any(), any(), any());
    }

    private EventBooking claimAndSettle(long keep) {
        service.holdForClaim(booking);
        assertEquals(DepositService.CLAIMED, booking.getDepositStatus());
        return service.settleClaim(booking, keep, "Grill knob broken");
    }

    @Test
    void theDepositIsSettledOnlyOnce() {
        when(eventRepo.moveDeposit(any(), any(), any())).thenReturn(0);   // someone else was first
        assertThrows(IllegalStateException.class, () -> service.returnedFine(booking));
        assertThrows(IllegalStateException.class, () -> service.holdForClaim(booking));
        verify(kafka, never()).send(any(), any(), any());
        assertEquals(900000L, assignment.getPayoutPaise());
    }

    @Test
    void anOpenClaimIsNotRefundedByTheSweep() {
        service.sweep();
        verify(eventRepo).findByDepositStatusIn(argThat(c -> !c.contains(DepositService.CLAIMED)));
    }

    @Test
    void keptMoneyAlsoReachesAVendorWhoseJobIsFinished_andTheTeamHearsWhenHeWasPaidBefore() {
        assignment.setStatus(VendorAssignmentStatus.DELIVERED);
        claimAndSettle(100000L);
        assertEquals(1000000L, assignment.getPayoutPaise());

        booking.setDepositStatus(DepositService.HELD);
        assignment.setPayoutStatus("PAID");
        claimAndSettle(100000L);
        assertEquals(1000000L, assignment.getPayoutPaise());
        verify(kafka).send(eq("event.booking.reminder"), any(), argThat(j -> j.contains("DAMAGE_PAY_VENDOR") && j.contains("100000")));
    }

    @Test
    void ordersFromOurOwnPageEndOnThePickupDate() {
        booking.setMenuDescription("{\"pickupDate\":\"2027-01-07\"}");
        assertEquals(LocalDate.of(2027, 1, 7), DepositService.rentalEnd(booking));
    }

    @Test
    void cancellingAfterPayingRefundsInFullAndUnpaidIsVoid() {
        service.onCancelled(booking);
        assertEquals(DepositService.REFUND_REQUESTED, booking.getDepositStatus());
        assertEquals(500000L, booking.getDepositRefundPaise());
        assertEquals(0L, booking.getDepositKeptPaise());

        EventBooking unpaid = EventBooking.builder().depositPaise(1000L).depositStatus(DepositService.UNPAID).build();
        service.onCancelled(unpaid);
        assertEquals(DepositService.VOID, unpaid.getDepositStatus());
    }

    @Test
    void advancePaymentHoldsTheDeposit() {
        booking.setDepositStatus(DepositService.UNPAID);
        service.onAdvancePaid(booking);
        assertEquals(DepositService.HELD, booking.getDepositStatus());
    }

    @Test
    void sweepRefundsInFullAfterTheGracePeriodOnly() {
        when(eventRepo.findByDepositStatusIn(any())).thenReturn(List.of(booking));
        service.sweep();
        assertEquals(DepositService.HELD, booking.getDepositStatus());    // rental ended yesterday: still in grace

        String old = LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(4).toString();
        booking.setMenuDescription("{\"endDate\":\"" + old + "\"}");
        service.sweep();
        assertEquals(DepositService.REFUND_REQUESTED, booking.getDepositStatus());
        assertEquals(500000L, booking.getDepositRefundPaise());
    }

    @Test
    void refundResultsUpdateStatusAndIgnoreOtherTypes() {
        booking.setDepositStatus(DepositService.REFUND_REQUESTED);
        booking.setDepositRefundPaise(500000L);
        service.onRefundResult("{\"bookingId\":\"" + booking.getId() + "\",\"type\":\"DRIVER_SETTLEMENT\",\"status\":\"PROCESSED\"}");
        assertEquals(DepositService.REFUND_REQUESTED, booking.getDepositStatus());
        service.onRefundResult("{\"bookingId\":\"" + booking.getId() + "\",\"type\":\"DEPOSIT_REFUND\",\"status\":\"FAILED\",\"error\":\"gateway down\"}");
        assertEquals(DepositService.REFUND_FAILED, booking.getDepositStatus());
        assertEquals("gateway down", booking.getDepositRefundError());
        service.onRefundResult("{\"bookingId\":\"" + booking.getId() + "\",\"type\":\"DEPOSIT_REFUND\",\"status\":\"PROCESSED\"}");
        assertEquals(DepositService.REFUNDED, booking.getDepositStatus());
        assertNotNull(booking.getDepositRefundedAt());
        assertEquals(500000L, DepositService.eventFields(booking).get("refundAmountPaise"));
    }

    @Test
    void theTeamHearsAboutTheFirstAndTheLastFailureOnly() {
        booking.setDepositStatus(DepositService.REFUND_REQUESTED);
        booking.setDepositRefundPaise(500000L);
        for (int tries = 1; tries <= 4; tries++) {
            booking.setDepositRefundAttempts(tries);
            service.applyResult(booking, DepositService.TYPE_REFUND, "FAILED", "no balance");
        }
        verify(kafka).send(eq("refund.failed"), anyString(), contains("\"amountPaise\":500000,\"tries\":1,\"willRetry\":true"));
        verify(kafka).send(eq("refund.failed"), anyString(), contains("\"tries\":3,\"willRetry\":false"));
        verify(kafka).send(eq("refund.failed"), anyString(), contains("\"tries\":4,\"willRetry\":false"));   // a manual retry
        verify(kafka, times(3)).send(eq("refund.failed"), anyString(), anyString());

        booking.setDepositAdjustPaise(5000L);
        service.applyResult(booking, DepositService.TYPE_ADJUST, "FAILED", "no balance");
        verify(kafka).send(eq("refund.failed"), anyString(), contains("Extra deposit refund\",\"amountPaise\":5000,\"tries\":1,\"willRetry\":false"));
        service.applyResult(booking, DepositService.TYPE_REFUND, "PROCESSED", null);
        verify(kafka, times(4)).send(eq("refund.failed"), anyString(), anyString());
    }

    @Test
    void adminCanGiveBackPartOfWhatWasKeptOnce() {
        claimAndSettle(200000L);
        EventBooking b = service.adminAdjust(booking.getId(), 50000L, "Customer showed the burner was cracked on delivery");
        assertEquals(150000L, b.getDepositKeptPaise());
        assertEquals(1050000L, b.getChefEarningsPaise());
        assertEquals(DepositService.REFUND_REQUESTED, b.getDepositAdjustStatus());
        assertThrows(IllegalStateException.class, () -> service.adminAdjust(booking.getId(), 1000L, "again"));
        assertThrows(IllegalArgumentException.class,
                () -> { booking.setDepositAdjustStatus(null); service.adminAdjust(booking.getId(), 900000L, "too much"); });
    }
}
