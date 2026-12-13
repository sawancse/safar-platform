package com.safar.services.service;

import com.safar.services.entity.ApplianceRentalAttributes;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.ServiceItem;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.ServiceListingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.access.AccessDeniedException;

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
    @Mock ServiceListingRepository listingRepo;
    @Mock KafkaTemplate<String, String> kafka;
    @Mock EventBookingService eventBookingService;
    @InjectMocks DepositService service;

    final UUID vendor = UUID.randomUUID();
    final UUID listingId = UUID.randomUUID();
    EventBooking booking;
    EventBookingVendor assignment;

    @BeforeEach
    void setUp() {
        ApplianceRentalAttributes listing = new ApplianceRentalAttributes();
        listing.setId(listingId);
        listing.setVendorUserId(vendor);
        when(listingRepo.findById(listingId)).thenReturn(Optional.of(listing));
        booking = EventBooking.builder().id(UUID.randomUUID()).bookingRef("SF-TEST0001")
                .serviceListingId(listingId).status(EventBookingStatus.ADVANCE_PAID)
                .eventDate(LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(1))
                .menuDescription("{\"endDate\":\"" + LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(1) + "\"}")
                .depositPaise(500000L).depositStatus(DepositService.HELD)
                .advanceRazorpayPaymentId("pay_1").advanceRazorpayOrderId("order_1")
                .chefEarningsPaise(900000L).build();
        when(eventRepo.findById(booking.getId())).thenReturn(Optional.of(booking));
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
        EventBooking b = service.vendorReturn(vendor, booking.getId(), 150000L, "Grill knob broken", "https://x.test/p.jpg");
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
        EventBooking b = service.vendorReturn(vendor, booking.getId(), null, null, null);
        assertEquals(500000L, b.getDepositRefundPaise());
        assertEquals(900000L, b.getChefEarningsPaise());
    }

    @Test
    void keepingAllNeedsNoRefund() {
        EventBooking b = service.vendorReturn(vendor, booking.getId(), 500000L, "Grill not returned", null);
        assertEquals(DepositService.KEPT, b.getDepositStatus());
        verify(kafka, never()).send(any(), any(), any());
    }

    @Test
    void vendorReturnIsValidated() {
        assertThrows(AccessDeniedException.class, () -> service.vendorReturn(UUID.randomUUID(), booking.getId(), 0L, null, null));
        assertThrows(IllegalArgumentException.class, () -> service.vendorReturn(vendor, booking.getId(), 600000L, "too much kept", null));
        assertThrows(IllegalArgumentException.class, () -> service.vendorReturn(vendor, booking.getId(), 1000L, "", null));
        assertThrows(IllegalArgumentException.class, () -> service.vendorReturn(vendor, booking.getId(), 1000L, "scratched", "javascript:x"));
        booking.setEventDate(LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(2));
        assertThrows(IllegalStateException.class, () -> service.vendorReturn(vendor, booking.getId(), 0L, null, null));
        booking.setEventDate(LocalDate.now(ZoneId.of("Asia/Kolkata")));
        booking.setDepositStatus(DepositService.UNPAID);
        assertThrows(IllegalStateException.class, () -> service.vendorReturn(vendor, booking.getId(), 0L, null, null));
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
    void adminCanGiveBackPartOfWhatWasKeptOnce() {
        service.vendorReturn(vendor, booking.getId(), 200000L, "Burner cracked", null);
        EventBooking b = service.adminAdjust(booking.getId(), 50000L, "Customer showed the burner was cracked on delivery");
        assertEquals(150000L, b.getDepositKeptPaise());
        assertEquals(1050000L, b.getChefEarningsPaise());
        assertEquals(DepositService.REFUND_REQUESTED, b.getDepositAdjustStatus());
        assertThrows(IllegalStateException.class, () -> service.adminAdjust(booking.getId(), 1000L, "again"));
        assertThrows(IllegalArgumentException.class,
                () -> { booking.setDepositAdjustStatus(null); service.adminAdjust(booking.getId(), 900000L, "too much"); });
    }
}
