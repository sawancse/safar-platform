package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.PartnerVendorRepository;
import com.safar.services.repository.ServiceListingAvailabilityRepository;
import com.safar.services.repository.ServiceListingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DriverSettlementTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Mock ServiceListingRepository listingRepo;
    @Mock ServiceListingAvailabilityRepository availabilityRepo;
    @Mock PartnerVendorRepository partnerVendorRepo;
    @Mock EventBookingRepository eventRepo;
    @Mock EventBookingVendorRepository assignmentRepo;
    @Mock CommissionRateService commissionRateService;
    @Mock EventBookingService eventBookingService;
    @Mock org.springframework.kafka.core.KafkaTemplate<String, String> kafka;
    @InjectMocks DriverBookingService service;

    final UUID vendorUser = UUID.randomUUID();
    final UUID stub = UUID.randomUUID();
    final UUID bookingId = UUID.randomUUID();
    EventBooking booking;

    /** Innova, ₹16/km, min 250 km/day, 2-day outstation estimated at 500 km. */
    EventBooking booking(Long quotedPaise) throws Exception {
        var card = DriverRateCard.parse(Map.of("cars", List.of(DriverRateCardTest.innovaPerKm())));
        var trip = new DriverRateCard.Trip("WITH_CAR", "innova", "OUTSTATION", 0, 2, 500, "06:00");
        var est = DriverRateCard.estimate(card, trip);
        Map<String, Object> md = new LinkedHashMap<>();
        md.put("type", "DRIVER_HIRE");
        md.put("partnerQuote", true);
        md.put("trip", Map.of("service", "WITH_CAR", "carId", "innova", "mode", "OUTSTATION", "hours", 0, "days", 2, "estKm", 500));
        md.put("rates", DriverRateCard.toMap(card));
        md.put("estimate", est.toMap());
        long total = est.total();
        if (quotedPaise != null) {
            md.put("quote", Map.of("listedPaise", est.total(), "quotedPaise", quotedPaise));
            total = quotedPaise;
        }
        return EventBooking.builder().id(bookingId).bookingRef("DR-TEST0001").status(EventBookingStatus.ADVANCE_PAID).eventTime("06:00")
                .advanceRazorpayPaymentId("pay_ABC").advanceRazorpayOrderId("order_XYZ")
                .totalAmountPaise(total).advanceAmountPaise(Math.round(total * 0.5)).menuDescription(JSON.writeValueAsString(md))
                .build();
    }

    @BeforeEach
    void setUp() {
        PartnerVendor pv = new PartnerVendor();
        pv.setId(stub);
        when(partnerVendorRepo.findAllByUserId(vendorUser)).thenReturn(List.of(pv));
        EventBookingVendor row = EventBookingVendor.builder().vendorId(stub).eventBookingId(bookingId)
                .status(VendorAssignmentStatus.CONFIRMED).build();
        when(assignmentRepo.findByEventBookingIdOrderByCreatedAtDesc(bookingId)).thenReturn(List.of(row));
        when(listingRepo.findById(any())).thenReturn(Optional.empty());
        when(eventRepo.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    void longerTripRaisesTheBillAndAddsTolls() throws Exception {
        booking = booking(null);
        when(eventRepo.findById(bookingId)).thenReturn(Optional.of(booking));
        long advance = booking.getAdvanceAmountPaise();

        var out = service.settle(vendorUser, bookingId,
                new DriverBookingService.Settlement(10_000, 10_640, null, null, 450_00L, 100_00L, "Mysuru + Ooty detour"));

        long sub = 640 * 1_600 + 2 * 30_000 + 30_000;
        long service = sub + Math.round(sub * 0.05);
        long finalTotal = service + 450_00 + 100_00;
        assertThat(out.getTotalAmountPaise()).isEqualTo(finalTotal);
        assertThat(out.getBalanceAmountPaise()).isEqualTo(finalTotal - advance);
        var st = JSON.readTree(out.getMenuDescription()).path("settlement");
        assertThat(st.path("km").asInt()).isEqualTo(640);
        assertThat(st.has("refundDuePaise")).isFalse();
        assertThat(DriverBookingService.needsSettlement(out.getMenuDescription())).isFalse();
    }

    @Test
    void partnerRevisionIsKeptAsARatio() throws Exception {
        var est = DriverRateCard.estimate(DriverRateCard.parse(Map.of("cars", List.of(DriverRateCardTest.innovaPerKm()))),
                new DriverRateCard.Trip("WITH_CAR", "innova", "OUTSTATION", 0, 2, 500, "06:00"));
        long quoted = Math.round(est.total() * 0.9);   // partner gave 10% off
        booking = booking(quoted);
        when(eventRepo.findById(bookingId)).thenReturn(Optional.of(booking));

        var out = service.settle(vendorUser, bookingId, new DriverBookingService.Settlement(0, 500, null, null, 0L, 0L, null));
        assertThat(out.getTotalAmountPaise()).isEqualTo(Math.round(est.total() * ((double) quoted / est.total())));
    }

    @Test
    void shortTripBelowAdvanceFlagsRefund() throws Exception {
        booking = booking(null);
        booking.setAdvanceAmountPaise(booking.getTotalAmountPaise() * 2);   // over-paid on purpose
        when(eventRepo.findById(bookingId)).thenReturn(Optional.of(booking));
        var out = service.settle(vendorUser, bookingId, new DriverBookingService.Settlement(0, 100, null, null, 0L, 0L, null));
        assertThat(out.getBalanceAmountPaise()).isZero();
        assertThat(JSON.readTree(out.getMenuDescription()).path("settlement").path("refundDuePaise").asLong()).isPositive();
    }

    @Test
    void rejectsBadReadingsAndWrongState() throws Exception {
        booking = booking(null);
        when(eventRepo.findById(bookingId)).thenReturn(Optional.of(booking));
        assertThatThrownBy(() -> service.settle(vendorUser, bookingId, new DriverBookingService.Settlement(500, 100, null, null, 0L, 0L, null)))
                .hasMessageContaining("End reading");
        booking.setStatus(EventBookingStatus.CONFIRMED);
        assertThatThrownBy(() -> service.settle(vendorUser, bookingId, new DriverBookingService.Settlement(0, 100, null, null, 0L, 0L, null)))
                .hasMessageContaining("advance paid");
        assertThatThrownBy(() -> service.settle(UUID.randomUUID(), bookingId, new DriverBookingService.Settlement(0, 100, null, null, 0L, 0L, null)))
                .hasMessageContaining("not assigned");
    }

    @Test
    void refundDueIsRequestedAutomatically() throws Exception {
        booking = booking(null);
        booking.setAdvanceAmountPaise(booking.getTotalAmountPaise() * 2);
        when(eventRepo.findById(bookingId)).thenReturn(Optional.of(booking));
        var out = service.settle(vendorUser, bookingId, new DriverBookingService.Settlement(0, 100, null, null, 0L, 0L, null));
        var refund = JSON.readTree(out.getMenuDescription()).path("settlement").path("refund");
        long due = JSON.readTree(out.getMenuDescription()).path("settlement").path("refundDuePaise").asLong();
        assertThat(refund.path("status").asText()).isEqualTo("REQUESTED");
        assertThat(refund.path("amountPaise").asLong()).isEqualTo(due);
        verify(kafka).send(eq("event.booking.refund.requested"), eq(bookingId.toString()),
                contains("\"razorpayPaymentId\":\"pay_ABC\""));
    }

    @Test
    void noRefundRequestWhenBalanceIsOwed() throws Exception {
        booking = booking(null);
        when(eventRepo.findById(bookingId)).thenReturn(Optional.of(booking));
        service.settle(vendorUser, bookingId, new DriverBookingService.Settlement(0, 700, null, null, 0L, 0L, null));
        verify(kafka, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    void billIsLockedOnceARefundIsSentButNotAfterAFailure() throws Exception {
        booking = booking(null);
        booking.setAdvanceAmountPaise(booking.getTotalAmountPaise() * 2);
        when(eventRepo.findById(bookingId)).thenReturn(Optional.of(booking));
        var settled = service.settle(vendorUser, bookingId, new DriverBookingService.Settlement(0, 100, null, null, 0L, 0L, null));
        assertThatThrownBy(() -> service.settle(vendorUser, bookingId, new DriverBookingService.Settlement(0, 120, null, null, 0L, 0L, null)))
                .hasMessageContaining("already been sent");

        service.applyRefundResult(settled, Map.of("status", "FAILED", "error", "Payment belongs to a different order"));
        var refund = JSON.readTree(settled.getMenuDescription()).path("settlement").path("refund");
        assertThat(refund.path("status").asText()).isEqualTo("FAILED");
        // After a failure the partner may correct the bill; a new refund is requested.
        service.settle(vendorUser, bookingId, new DriverBookingService.Settlement(0, 120, null, null, 0L, 0L, null));
        verify(kafka, times(2)).send(eq("event.booking.refund.requested"), anyString(), anyString());
    }

    @Test
    void processedResultIsRecordedAndRetryRefused() throws Exception {
        booking = booking(null);
        booking.setAdvanceAmountPaise(booking.getTotalAmountPaise() * 2);
        when(eventRepo.findById(bookingId)).thenReturn(Optional.of(booking));
        var settled = service.settle(vendorUser, bookingId, new DriverBookingService.Settlement(0, 100, null, null, 0L, 0L, null));
        service.applyRefundResult(settled, Map.of("status", "PROCESSED", "gatewayRefundId", "rfnd_1"));
        var refund = JSON.readTree(settled.getMenuDescription()).path("settlement").path("refund");
        assertThat(refund.path("status").asText()).isEqualTo("PROCESSED");
        assertThat(refund.path("gatewayRefundId").asText()).isEqualTo("rfnd_1");
        assertThatThrownBy(() -> service.retryRefund(bookingId)).hasMessageContaining("already processed");
    }

    @Test
    void adminRetryResendsAFailedRefund() throws Exception {
        booking = booking(null);
        booking.setAdvanceAmountPaise(booking.getTotalAmountPaise() * 2);
        when(eventRepo.findById(bookingId)).thenReturn(Optional.of(booking));
        var settled = service.settle(vendorUser, bookingId, new DriverBookingService.Settlement(0, 100, null, null, 0L, 0L, null));
        service.applyRefundResult(settled, Map.of("status", "FAILED", "error", "gateway timeout"));
        var out = service.retryRefund(bookingId);
        var refund = JSON.readTree(out.getMenuDescription()).path("settlement").path("refund");
        assertThat(refund.path("status").asText()).isEqualTo("REQUESTED");
        assertThat(refund.path("attempts").asInt()).isEqualTo(2);
        verify(kafka, times(2)).send(eq("event.booking.refund.requested"), anyString(), anyString());
    }
}
