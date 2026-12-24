package com.safar.booking.service;

import com.safar.booking.dto.BookingResponse;
import com.safar.booking.dto.CreateBookingRequest;
import com.safar.booking.entity.Booking;
import com.safar.booking.entity.enums.BookingStatus;
import com.safar.booking.repository.BookingGuestRepository;
import com.safar.booking.repository.BookingInclusionRepository;
import com.safar.booking.repository.BookingRepository;
import com.safar.booking.repository.BookingRoomSelectionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BookingServiceTest {

    @Mock BookingRepository bookingRepo;
    @Mock BookingInclusionRepository inclusionRepo;
    @Mock BookingRoomSelectionRepository roomSelectionRepo;
    @Mock BookingGuestRepository guestRepo;
    @Mock StringRedisTemplate redis;
    @Mock KafkaTemplate<String, String> kafka;
    @Mock ListingServiceClient listingClient;
    @Mock ValueOperations<String, String> valueOps;
    @Mock StayRefundService stayRefundService;

    @InjectMocks BookingService bookingService;

    private final UUID guestId = UUID.randomUUID();
    private final UUID listingId = UUID.randomUUID();
    private final UUID hostId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(listingClient.getListingType(any())).thenReturn("HOME");
        when(inclusionRepo.findByBookingId(any())).thenReturn(java.util.List.of());
        when(roomSelectionRepo.findByBookingId(any())).thenReturn(java.util.List.of());
        when(guestRepo.findByBookingId(any())).thenReturn(java.util.List.of());
        // createBooking registers an after-commit Kafka synchronization (prod runs @Transactional);
        // simulate an active transaction so that registration succeeds in this unit test.
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
    }

    @org.junit.jupiter.api.AfterEach
    void clearTxSync() {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private Map<String, Object> availableResponse() {
        return Map.of("available", true, "maxGuests", 10, "totalRooms", 5,
                "petFriendly", false, "maxPets", 0);
    }

    private Map<String, Object> unavailableResponse() {
        return Map.of("available", false, "maxGuests", 10, "totalRooms", 5,
                "petFriendly", false, "maxPets", 0);
    }

    private CreateBookingRequest request(LocalDateTime in, LocalDateTime out) {
        return CreateBookingRequest.builder()
                .listingId(listingId).checkIn(in).checkOut(out)
                .guestsCount(2).roomsCount(1)
                .guestFirstName("John").guestLastName("Doe")
                .guestEmail("john@example.com").guestPhone("9876543210")
                .bookingFor("self").travelForWork(false).airportShuttle(false)
                .build();
    }

    @Test
    void createBooking_availableProperty_createsPendingPayment() {
        LocalDateTime checkIn  = LocalDateTime.of(2025, 12, 20, 14, 0);
        LocalDateTime checkOut = LocalDateTime.of(2025, 12, 25, 14, 0);

        when(listingClient.checkAvailability(eq(listingId), any(), any())).thenReturn(availableResponse());
        when(listingClient.getBasePricePaise(listingId)).thenReturn(500000L);
        when(listingClient.getHostId(listingId)).thenReturn(hostId);
        when(listingClient.getListingType(listingId)).thenReturn("HOME");
        when(listingClient.getPricingUnit(listingId)).thenReturn("NIGHT");
        when(listingClient.getHostTier(hostId)).thenReturn("STARTER");
        when(bookingRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BookingResponse resp = bookingService.createBooking(guestId, request(checkIn, checkOut));

        assertThat(resp.status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(resp.guestId()).isEqualTo(guestId);
        assertThat(resp.nights()).isEqualTo(5);
        // booking.created publishes in an after-commit synchronization — simulate the commit
        org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()
                .forEach(org.springframework.transaction.support.TransactionSynchronization::afterCommit);
        verify(kafka).send(eq("booking.created"), anyString());
    }

    @Test
    void createBooking_chargesHostPricingRules() {
        LocalDateTime checkIn  = LocalDateTime.of(2025, 12, 30, 14, 0);
        LocalDateTime checkOut = LocalDateTime.of(2026, 1, 1, 11, 0);
        when(listingClient.checkAvailability(eq(listingId), any(), any())).thenReturn(availableResponse());
        when(listingClient.getBasePricePaise(listingId)).thenReturn(280000L);
        when(listingClient.getStayPrices(listingId, checkIn.toLocalDate(), checkOut.toLocalDate()))
                .thenReturn(new StayPrices(532000L, Map.of()));   // 2 nights at 5% off
        when(listingClient.getHostId(listingId)).thenReturn(hostId);
        when(listingClient.getPricingUnit(listingId)).thenReturn("NIGHT");
        when(bookingRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        assertThat(bookingService.createBooking(guestId, request(checkIn, checkOut)).baseAmountPaise()).isEqualTo(532000L);
    }

    @Test
    void createBooking_monthlyRentIgnoresPricingRules() {
        LocalDateTime checkIn  = LocalDateTime.of(2026, 1, 1, 14, 0);
        when(listingClient.checkAvailability(eq(listingId), any(), any())).thenReturn(availableResponse());
        when(listingClient.getBasePricePaise(listingId)).thenReturn(5500000L);
        when(listingClient.getHostId(listingId)).thenReturn(hostId);
        when(listingClient.getPricingUnit(listingId)).thenReturn("MONTH");
        when(bookingRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        assertThat(bookingService.createBooking(guestId, request(checkIn, checkIn.plusDays(30))).baseAmountPaise()).isEqualTo(5500000L);
        verify(listingClient, never()).getStayPrices(any(), any(), any());
    }

    @Test
    void createBooking_unavailableProperty_throws() {
        LocalDateTime checkIn  = LocalDateTime.of(2025, 12, 20, 14, 0);
        LocalDateTime checkOut = LocalDateTime.of(2025, 12, 25, 14, 0);

        when(listingClient.checkAvailability(eq(listingId), any(), any())).thenReturn(unavailableResponse());

        assertThatThrownBy(() -> bookingService.createBooking(guestId, request(checkIn, checkOut)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not available");
    }

    @Test
    void createBooking_neverChargesHostMicroInsurance_evenIfListingStillHasItOn() {
        // Switched off 2026-12-16: a fee labelled insurance with no insurer behind it.
        LocalDateTime checkIn  = LocalDateTime.of(2025, 12, 1, 14, 0);
        LocalDateTime checkOut = LocalDateTime.of(2025, 12, 16, 11, 0);

        when(listingClient.checkAvailability(eq(listingId), any(), any())).thenReturn(availableResponse());
        when(listingClient.getBasePricePaise(listingId)).thenReturn(500000L);
        when(listingClient.getHostId(listingId)).thenReturn(hostId);
        when(listingClient.getListingType(listingId)).thenReturn("HOME");
        when(listingClient.getPricingUnit(listingId)).thenReturn("NIGHT");
        when(listingClient.getHostTier(hostId)).thenReturn("STARTER");
        org.mockito.Mockito.lenient().when(listingClient.isInsuranceEnabled(listingId)).thenReturn(true);
        org.mockito.Mockito.lenient().when(listingClient.getInsuranceAmountPaise(listingId)).thenReturn(150000L);
        when(bookingRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BookingResponse resp = bookingService.createBooking(guestId, request(checkIn, checkOut));

        assertThat(resp.insuranceAmountPaise()).isZero();
    }

    @Test
    void createBooking_calculatesGstAt18Percent() {
        LocalDateTime checkIn  = LocalDateTime.of(2025, 12, 20, 14, 0);
        LocalDateTime checkOut = LocalDateTime.of(2025, 12, 22, 14, 0); // 2 nights

        when(listingClient.checkAvailability(eq(listingId), any(), any())).thenReturn(availableResponse());
        when(listingClient.getBasePricePaise(listingId)).thenReturn(500000L);
        when(listingClient.getHostId(listingId)).thenReturn(hostId);
        when(listingClient.getListingType(listingId)).thenReturn("HOME");
        when(listingClient.getPricingUnit(listingId)).thenReturn("NIGHT");
        when(listingClient.getHostTier(hostId)).thenReturn("STARTER");
        when(bookingRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BookingResponse resp = bookingService.createBooking(guestId, request(checkIn, checkOut));

        long expectedBase = 1000000L; // 2 * 500,000
        long expectedGst = Math.round(expectedBase * 0.18); // 180,000
        assertThat(resp.baseAmountPaise()).isEqualTo(expectedBase);
        assertThat(resp.gstAmountPaise()).isEqualTo(expectedGst);
    }

    @Test
    void confirmBooking_pendingPayment_transitionsToConfirmed() {
        UUID bookingId = UUID.randomUUID();
        Booking booking = Booking.builder()
                .id(bookingId).guestId(guestId).hostId(hostId).listingId(listingId)
                .checkIn(LocalDateTime.of(2025, 12, 20, 14, 0))
                .checkOut(LocalDateTime.of(2025, 12, 25, 11, 0))
                .guestsCount(2).nights(5).bookingRef("SAF-BKG-TEST1")
                .status(BookingStatus.PENDING_PAYMENT)
                .baseAmountPaise(2500000L).insuranceAmountPaise(75000L)
                .gstAmountPaise(450000L).totalAmountPaise(3025000L)
                .hostPayoutPaise(2500000L).build();

        when(bookingRepo.findById(bookingId)).thenReturn(Optional.of(booking));
        when(bookingRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BookingResponse resp = bookingService.confirmBooking(bookingId);

        assertThat(resp.status()).isEqualTo(BookingStatus.CONFIRMED);
        verify(kafka).send(eq("booking.confirmed"), eq(bookingId.toString()));
    }

    private Booking pendingStay(String mode) {
        Booking b = Booking.builder()
                .id(UUID.randomUUID()).guestId(guestId).hostId(hostId).listingId(listingId)
                .checkIn(LocalDateTime.of(2025, 12, 20, 14, 0))
                .checkOut(LocalDateTime.of(2025, 12, 25, 11, 0))
                .guestsCount(2).nights(5).bookingRef("SAF-BKG-CASH")
                .status(BookingStatus.PENDING_PAYMENT).paymentMode(mode)
                .securityDepositPaise(50000L).securityDepositStatus("PENDING")
                .baseAmountPaise(2500000L).insuranceAmountPaise(75000L)
                .gstAmountPaise(450000L).totalAmountPaise(3025000L)
                .hostPayoutPaise(2500000L).build();
        when(bookingRepo.findById(b.getId())).thenReturn(Optional.of(b));
        when(bookingRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        return b;
    }

    @Test
    void cashRequest_byGuest_staysPendingAndHoldsNothing() {
        Booking b = pendingStay("PREPAID");

        bookingService.requestCashOnArrival(b.getId(), guestId);

        assertThat(b.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(b.getPaymentMode()).isEqualTo("PAY_AT_PROPERTY");
        assertThat(b.getDueAtPropertyPaise()).isEqualTo(3025000L);
        verify(listingClient, never()).blockDates(any(), any(), any());
        verify(kafka, never()).send(eq("booking.confirmed"), anyString());
    }

    @Test
    void cashRequest_refusedForOthersAndForPartPayment() {
        Booking b = pendingStay("PREPAID");
        Booking part = pendingStay("PARTIAL_PREPAID");
        assertThatThrownBy(() -> bookingService.requestCashOnArrival(b.getId(), UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bookingService.requestCashOnArrival(part.getId(), guestId))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void unpaidStay_onlyItsHostCanConfirm() {
        Booking b = pendingStay("PAY_AT_PROPERTY");
        for (UUID other : java.util.List.of(guestId, UUID.randomUUID())) {
            assertThatThrownBy(() -> bookingService.confirmUnpaidByHost(b.getId(), other))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(b.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);

        bookingService.confirmUnpaidByHost(b.getId(), hostId);

        assertThat(b.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        verify(listingClient).blockDates(eq(listingId), any(), any());
        verify(kafka).send("booking.confirmed", b.getId().toString());
    }

    @Test
    void hostConfirmingUnpaidStay_owesEverythingAtProperty() {
        Booking b = pendingStay("PREPAID");

        bookingService.confirmUnpaidByHost(b.getId(), hostId);

        assertThat(b.getPaymentMode()).isEqualTo("PAY_AT_PROPERTY");
        assertThat(b.getDueAtPropertyPaise()).isEqualTo(3025000L);
        assertThat(b.getSecurityDepositStatus()).isEqualTo("PENDING"); // not collected yet
    }

    @Test
    void hostCannotConfirmBeforeTheAdvanceIsPaid() {
        Booking b = pendingStay("PARTIAL_PREPAID");
        assertThatThrownBy(() -> bookingService.confirmUnpaidByHost(b.getId(), hostId))
                .isInstanceOf(IllegalStateException.class);
        assertThat(b.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
    }

    @Test
    void onlinePaymentAfterCashRequest_leavesNothingDue() {
        Booking waiting = pendingStay("PAY_AT_PROPERTY");
        Booking accepted = pendingStay("PREPAID");
        bookingService.confirmUnpaidByHost(accepted.getId(), hostId);

        for (Booking b : java.util.List.of(waiting, accepted)) {
            bookingService.confirmBooking(b.getId());
            assertThat(b.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(b.getPaymentMode()).isEqualTo("PREPAID");
            assertThat(b.getDueAtPropertyPaise()).isZero();
            assertThat(b.getSecurityDepositStatus()).isEqualTo("COLLECTED");
        }
    }

    private static org.springframework.security.core.Authentication login(UUID user, String role) {
        return new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                user.toString(), null, java.util.List.of(
                        new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role)));
    }

    @Test
    void bookingDetails_onlyForGuestHostAndAdmin() {
        Booking b = pendingStay("PREPAID");
        assertThatCode(() -> bookingService.requireParticipant(b.getId(), login(guestId, "GUEST"))).doesNotThrowAnyException();
        assertThatCode(() -> bookingService.requireParticipant(b.getId(), login(hostId, "HOST"))).doesNotThrowAnyException();
        assertThatCode(() -> bookingService.requireParticipant(b.getId(), login(UUID.randomUUID(), "ADMIN"))).doesNotThrowAnyException();
        for (String role : java.util.List.of("GUEST", "HOST")) {
            assertThatThrownBy(() -> bookingService.requireParticipant(b.getId(), login(UUID.randomUUID(), role)))
                    .isInstanceOf(java.util.NoSuchElementException.class);
        }
    }

    @Test
    void serviceRequest_mustBelongToTheCallersOwnBooking() {
        Booking mine = pendingStay("PREPAID");
        var requests = mock(MaintenanceRequestService.class);
        var controller = new com.safar.booking.controller.ServiceRequestController(requests, bookingService);
        var someoneElses = new com.safar.booking.entity.MaintenanceRequest();
        someoneElses.setBookingId(UUID.randomUUID());
        UUID requestId = UUID.randomUUID();
        when(requests.getRequest(requestId)).thenReturn(someoneElses);

        assertThatThrownBy(() -> controller.getComments(login(guestId, "GUEST"), mine.getId(), requestId))
                .isInstanceOf(java.util.NoSuchElementException.class);
        verify(requests, never()).getComments(any());

        someoneElses.setBookingId(mine.getId());
        controller.getComments(login(guestId, "GUEST"), mine.getId(), requestId);
        verify(requests).getComments(requestId);
    }

    @Test
    void cancelBooking_confirmed_transitionsToCancelled() {
        UUID bookingId = UUID.randomUUID();
        Booking booking = Booking.builder()
                .id(bookingId).guestId(guestId).hostId(hostId).listingId(listingId)
                .checkIn(StayCancellation.nowIst().plusDays(10))
                .checkOut(StayCancellation.nowIst().plusDays(15))
                .guestsCount(2).nights(5).bookingRef("SAF-BKG-TEST2")
                .status(BookingStatus.CONFIRMED).cancellationPolicy("MODERATE")
                .baseAmountPaise(2500000L).insuranceAmountPaise(75000L)
                .gstAmountPaise(450000L).totalAmountPaise(3025000L)
                .hostPayoutPaise(2500000L).build();

        when(bookingRepo.findById(bookingId)).thenReturn(Optional.of(booking));
        when(bookingRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BookingResponse resp = bookingService.cancelBooking(bookingId, guestId, "Change of plans");

        assertThat(resp.status()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(resp.cancellationReason()).isEqualTo("Change of plans");
        verify(redis).delete(anyString());
        verify(kafka).send(eq("booking.cancelled"), eq(bookingId.toString()));
        verify(stayRefundService).onCancelled(eq(booking), argThat(r -> r.percent() == 100));
    }

    private Booking stay(BookingStatus status, LocalDateTime checkIn) {
        Booking b = Booking.builder().id(UUID.randomUUID()).guestId(guestId).hostId(hostId).listingId(listingId)
                .checkIn(checkIn).checkOut(checkIn.plusDays(3)).guestsCount(2).nights(3).bookingRef("SAF-BKG-STAY")
                .status(status).cancellationPolicy("FREE").totalAmountPaise(300000L).baseAmountPaise(300000L)
                .gstAmountPaise(0L).insuranceAmountPaise(0L).hostPayoutPaise(300000L).build();
        when(bookingRepo.findById(b.getId())).thenReturn(Optional.of(b));
        when(bookingRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        return b;
    }

    @Test
    void onceTheStayBegan_guestAndHostCannotCancel_adminCanWithoutRefund() {
        LocalDateTime now = StayCancellation.nowIst();
        for (Booking b : java.util.List.of(stay(BookingStatus.CHECKED_IN, now.minusDays(1)), stay(BookingStatus.CHECKED_IN, now.plusHours(3)),
                stay(BookingStatus.NO_SHOW, now.minusDays(1)), stay(BookingStatus.CONFIRMED, now.minusMinutes(5)),
                stay(BookingStatus.CONFIRMED, now.minusDays(30)))) {
            BookingStatus before = b.getStatus();
            for (UUID who : java.util.List.of(guestId, hostId)) {
                assertThatThrownBy(() -> bookingService.cancelBooking(b.getId(), who, "x"))
                        .isInstanceOf(IllegalStateException.class).hasMessageContaining("can't be cancelled anymore");
                assertThat(bookingService.cancellationPreview(b.getId(), who)).containsEntry("allowed", false);
            }
            assertThat(b.getStatus()).isEqualTo(before);
        }
        verifyNoInteractions(stayRefundService);
        Booking b = stay(BookingStatus.CHECKED_IN, now.minusDays(1));
        assertThat(bookingService.adminCancelBooking(b.getId(), "left early").status()).isEqualTo(BookingStatus.CANCELLED);
        verify(stayRefundService).onCancelled(eq(b), argThat(r -> r.percent() == null));
    }

    @Test
    void hostCannotEndTheGuestsRightToCancelAheadOfTime() {
        LocalDateTime later = StayCancellation.nowIst().plusDays(3);
        Booking b = stay(BookingStatus.CONFIRMED, later);
        assertThatThrownBy(() -> bookingService.markNoShow(b.getId(), hostId)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> bookingService.checkInBooking(b.getId(), hostId)).isInstanceOf(IllegalStateException.class);
        assertThat(b.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void cancellationPreview_isOnlyForTheGuestAndHost() {
        Booking b = stay(BookingStatus.CONFIRMED, StayCancellation.nowIst().plusHours(30));
        assertThat(bookingService.cancellationPreview(b.getId(), guestId)).containsEntry("refundPercent", 50);
        assertThat(bookingService.cancellationPreview(b.getId(), hostId)).containsEntry("refundPercent", 100);
        assertThatThrownBy(() -> bookingService.cancellationPreview(b.getId(), UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void checkInBooking_confirmed_transitionsToCheckedIn() {
        UUID bookingId = UUID.randomUUID();
        Booking booking = Booking.builder()
                .id(bookingId).guestId(guestId).hostId(hostId).listingId(listingId)
                .checkIn(LocalDateTime.of(2025, 12, 20, 14, 0))
                .checkOut(LocalDateTime.of(2025, 12, 25, 11, 0))
                .guestsCount(2).nights(5).bookingRef("SAF-BKG-CI01")
                .status(BookingStatus.CONFIRMED)
                .baseAmountPaise(2500000L).insuranceAmountPaise(75000L)
                .gstAmountPaise(450000L).totalAmountPaise(3025000L)
                .hostPayoutPaise(2500000L).build();

        when(bookingRepo.findById(bookingId)).thenReturn(Optional.of(booking));
        when(bookingRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BookingResponse resp = bookingService.checkInBooking(bookingId, hostId);

        assertThat(resp.status()).isEqualTo(BookingStatus.CHECKED_IN);
        verify(kafka).send(eq("booking.checked-in"), eq(bookingId.toString()));
    }

    @Test
    void checkInBooking_wrongHost_throws() {
        UUID bookingId = UUID.randomUUID();
        UUID wrongHost = UUID.randomUUID();
        Booking booking = Booking.builder()
                .id(bookingId).guestId(guestId).hostId(hostId).listingId(listingId)
                .checkIn(LocalDateTime.of(2025, 12, 20, 14, 0))
                .checkOut(LocalDateTime.of(2025, 12, 25, 11, 0))
                .guestsCount(2).nights(5).bookingRef("SAF-BKG-CI02")
                .status(BookingStatus.CONFIRMED)
                .baseAmountPaise(2500000L).insuranceAmountPaise(75000L)
                .gstAmountPaise(450000L).totalAmountPaise(3025000L)
                .hostPayoutPaise(2500000L).build();

        when(bookingRepo.findById(bookingId)).thenReturn(Optional.of(booking));

        assertThatThrownBy(() -> bookingService.checkInBooking(bookingId, wrongHost))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("do not have permission");
    }

    @Test
    void checkInBooking_notConfirmed_throws() {
        UUID bookingId = UUID.randomUUID();
        Booking booking = Booking.builder()
                .id(bookingId).guestId(guestId).hostId(hostId).listingId(listingId)
                .checkIn(LocalDateTime.of(2025, 12, 20, 14, 0))
                .checkOut(LocalDateTime.of(2025, 12, 25, 11, 0))
                .guestsCount(2).nights(5).bookingRef("SAF-BKG-CI03")
                .status(BookingStatus.PENDING_PAYMENT)
                .baseAmountPaise(2500000L).insuranceAmountPaise(75000L)
                .gstAmountPaise(450000L).totalAmountPaise(3025000L)
                .hostPayoutPaise(2500000L).build();

        when(bookingRepo.findById(bookingId)).thenReturn(Optional.of(booking));

        assertThatThrownBy(() -> bookingService.checkInBooking(bookingId, hostId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Only CONFIRMED");
    }

    @Test
    void completeBooking_checkedIn_transitionsToCompleted() {
        UUID bookingId = UUID.randomUUID();
        Booking booking = Booking.builder()
                .id(bookingId).guestId(guestId).hostId(hostId).listingId(listingId)
                .checkIn(LocalDateTime.of(2025, 12, 20, 14, 0))
                .checkOut(LocalDateTime.of(2025, 12, 25, 11, 0))
                .guestsCount(2).nights(5).bookingRef("SAF-BKG-CO01")
                .status(BookingStatus.CHECKED_IN)
                .baseAmountPaise(2500000L).insuranceAmountPaise(75000L)
                .gstAmountPaise(450000L).totalAmountPaise(3025000L)
                .hostPayoutPaise(2500000L).build();

        when(bookingRepo.findById(bookingId)).thenReturn(Optional.of(booking));
        when(bookingRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BookingResponse resp = bookingService.completeBooking(bookingId, hostId);

        assertThat(resp.status()).isEqualTo(BookingStatus.COMPLETED);
        verify(kafka).send(eq("booking.completed"), eq(bookingId.toString()));
    }

    @Test
    void completeBooking_notCheckedIn_throws() {
        UUID bookingId = UUID.randomUUID();
        Booking booking = Booking.builder()
                .id(bookingId).guestId(guestId).hostId(hostId).listingId(listingId)
                .checkIn(LocalDateTime.of(2025, 12, 20, 14, 0))
                .checkOut(LocalDateTime.of(2025, 12, 25, 11, 0))
                .guestsCount(2).nights(5).bookingRef("SAF-BKG-CO02")
                .status(BookingStatus.CONFIRMED)
                .baseAmountPaise(2500000L).insuranceAmountPaise(75000L)
                .gstAmountPaise(450000L).totalAmountPaise(3025000L)
                .hostPayoutPaise(2500000L).build();

        when(bookingRepo.findById(bookingId)).thenReturn(Optional.of(booking));

        assertThatThrownBy(() -> bookingService.completeBooking(bookingId, hostId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Only CHECKED_IN");
    }

    @Test
    void markNoShow_confirmed_transitionsToNoShow() {
        UUID bookingId = UUID.randomUUID();
        Booking booking = Booking.builder()
                .id(bookingId).guestId(guestId).hostId(hostId).listingId(listingId)
                .checkIn(LocalDateTime.of(2025, 12, 20, 14, 0))
                .checkOut(LocalDateTime.of(2025, 12, 25, 11, 0))
                .guestsCount(2).nights(5).bookingRef("SAF-BKG-NS01")
                .status(BookingStatus.CONFIRMED)
                .baseAmountPaise(2500000L).insuranceAmountPaise(75000L)
                .gstAmountPaise(450000L).totalAmountPaise(3025000L)
                .hostPayoutPaise(2500000L).build();

        when(bookingRepo.findById(bookingId)).thenReturn(Optional.of(booking));
        when(bookingRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BookingResponse resp = bookingService.markNoShow(bookingId, hostId);

        assertThat(resp.status()).isEqualTo(BookingStatus.NO_SHOW);
    }

    @Test
    void cancelBooking_alreadyCancelled_throws() {
        UUID bookingId = UUID.randomUUID();
        Booking booking = Booking.builder()
                .id(bookingId).guestId(guestId).hostId(hostId).listingId(listingId)
                .checkIn(LocalDateTime.of(2025, 12, 20, 14, 0))
                .checkOut(LocalDateTime.of(2025, 12, 25, 11, 0))
                .guestsCount(2).nights(5).bookingRef("SAF-BKG-TEST3")
                .status(BookingStatus.CANCELLED)
                .baseAmountPaise(2500000L).insuranceAmountPaise(75000L)
                .gstAmountPaise(450000L).totalAmountPaise(3025000L)
                .hostPayoutPaise(2500000L).build();

        when(bookingRepo.findById(bookingId)).thenReturn(Optional.of(booking));

        assertThatThrownBy(() -> bookingService.cancelBooking(bookingId, guestId, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot be cancelled");
    }

    @Test
    void adminCancel_freesRoomsOfAConfirmedBooking_butNothingForAnUnpaidOne() {
        UUID room = UUID.randomUUID();
        Booking b = stay(BookingStatus.CONFIRMED, StayCancellation.nowIst().plusDays(5));
        b.setRoomTypeId(room);
        b.setRoomsCount(2);
        bookingService.adminCancelBooking(b.getId(), "x");
        verify(listingClient).incrementRoomTypeAvailability(eq(room), any(), any(), eq(2));
        verify(listingClient).unblockDates(eq(listingId), any(), any());

        clearInvocations(listingClient);
        Booking unpaid = stay(BookingStatus.PENDING_PAYMENT, StayCancellation.nowIst().plusDays(5));
        unpaid.setRoomTypeId(room);
        bookingService.adminCancelBooking(unpaid.getId(), "x");
        verify(listingClient, never()).incrementRoomTypeAvailability(any(), any(), any(), anyInt());
        verify(listingClient, never()).unblockDates(any(), any(), any());
    }
}
