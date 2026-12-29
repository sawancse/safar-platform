package com.safar.services.service;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.RentalCheck;
import com.safar.services.entity.RentalPhoto;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.repository.*;
import com.safar.services.service.RentalCheckService.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RentalCheckServiceTest {

    static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    static final String D = RentalPhoto.DELIVERY, R = RentalPhoto.RETURN;

    final EventBookingRepository bookings = mock(EventBookingRepository.class);
    final RentalPhotoRepository photoRepo = mock(RentalPhotoRepository.class);
    final RentalCheckRepository checkRepo = mock(RentalCheckRepository.class);
    final RentalPhotoStore store = mock(RentalPhotoStore.class);
    @SuppressWarnings("unchecked") final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    final EventBookingVendorRepository assignments = mock(EventBookingVendorRepository.class);
    // the real money code, so the amounts are checked too
    final DepositService deposits = new DepositService(bookings, assignments, kafka, mock(EventBookingService.class));
    final RentalCheckService service = new RentalCheckService(bookings, photoRepo, checkRepo, store, deposits,
            assignments, mock(PartnerVendorRepository.class), kafka);

    final List<RentalPhoto> photos = new ArrayList<>();
    final UUID id = UUID.randomUUID();
    RentalCheck check;
    EventBooking b;

    @BeforeEach
    void setUp() {
        b = EventBooking.builder().id(id).bookingRef("SE-1").eventType("APPLIANCE_RENTAL").customerId(UUID.randomUUID())
                .status(EventBookingStatus.ADVANCE_PAID).eventDate(TODAY)
                .menuDescription("{\"type\":\"APPLIANCE_RENTAL\",\"items\":[{\"key\":\"tandoor\",\"label\":\"Tandoor\",\"qty\":2},{\"key\":\"grill\",\"label\":\"Grill\",\"qty\":1}],\"pickupDate\":\"" + TODAY.plusDays(2) + "\"}")
                .depositPaise(500_000L).depositStatus("HELD").advanceRazorpayPaymentId("pay_1").chefEarningsPaise(0L).build();
        when(bookings.findById(id)).thenReturn(Optional.of(b));
        when(bookings.save(any())).thenAnswer(i -> i.getArgument(0));
        when(bookings.moveDeposit(any(), any(), any())).thenAnswer(i -> i.getArgument(1).equals(b.getDepositStatus()) ? 1 : 0);
        when(assignments.findByEventBookingIdOrderByCreatedAtDesc(any())).thenReturn(List.of());
        when(checkRepo.findById(id)).thenAnswer(i -> Optional.ofNullable(check));
        when(checkRepo.save(any())).thenAnswer(i -> check = i.getArgument(0));
        when(photoRepo.findByEventBookingIdOrderByCreatedAt(id)).thenReturn(photos);
        when(photoRepo.save(any())).thenAnswer(i -> { RentalPhoto p = i.getArgument(0); p.setId(UUID.randomUUID()); photos.add(p); return p; });
        when(photoRepo.findById(any())).thenAnswer(i -> photos.stream().filter(p -> p.getId().equals(i.getArgument(0))).findFirst());
        doAnswer(i -> photos.remove((RentalPhoto) i.getArgument(0))).when(photoRepo).delete(any());
        when(store.store(any(), any())).thenAnswer(i -> "rental-photos/" + UUID.randomUUID());
    }

    private RentalView add(Side side, String stage, String item) { return service.addPhoto(id, side, stage, item, new byte[]{1}); }
    private static ClaimLine line(String item, String kind, long paise) { return new ClaimLine(item, "a made-up label", kind, paise, "Burner cracked"); }
    private void start() { b.setJobStartedAt(OffsetDateTime.now()); }
    private RentalView claim(ClaimLine... lines) { return service.returned(id, new Return(false, List.of(lines))); }

    @Test
    void manyPhotosPerItem_upToTheLimit_andOnlyOfWhatWasBooked() {
        for (int i = 0; i < 10; i++) add(Side.VENDOR, D, "tandoor");
        assertThatThrownBy(() -> add(Side.VENDOR, D, "tandoor")).hasMessageContaining("up to 10");
        add(Side.VENDOR, D, "grill");                    // each item has its own ten
        assertThat(add(Side.CUSTOMER, D, "tandoor").photos()).hasSize(12);   // and the customer too
        assertThatThrownBy(() -> add(Side.VENDOR, D, "sofa")).hasMessageContaining("not in the booking");
        assertThatThrownBy(() -> add(Side.ADMIN, D, "grill")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> add(Side.VENDOR, "OTHER", "grill")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deliveryPhotosAreFixedOnceTheJobStarted() {
        UUID mine = add(Side.VENDOR, D, "grill").photos().get(0).id();
        assertThatThrownBy(() -> service.removePhoto(id, Side.CUSTOMER, mine)).isInstanceOf(NoSuchElementException.class);
        b.setJobStartedAt(OffsetDateTime.now().minusHours(1));
        assertThatThrownBy(() -> add(Side.VENDOR, D, "grill")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.removePhoto(id, Side.VENDOR, mine)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.saveDelivery(id, new Delivery(true, null))).isInstanceOf(IllegalStateException.class);
        add(Side.CUSTOMER, D, "grill");                  // the customer may still look and photograph
        b.setJobStartedAt(OffsetDateTime.now().minusHours(13));
        assertThatThrownBy(() -> add(Side.CUSTOMER, D, "grill")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void withoutTheStartCode_deliveryPhotosStillCloseADayLater() {
        b.setEventDate(TODAY.minusDays(2));
        assertThatThrownBy(() -> add(Side.VENDOR, D, "grill")).isInstanceOf(IllegalStateException.class);
        b.setEventDate(TODAY.plusDays(2));
        assertThatThrownBy(() -> add(Side.VENDOR, D, "grill")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> add(Side.VENDOR, R, "grill")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void atTheDelivery_theDepositCantBeGivenAwayByMistake() {
        assertThat(service.view(id, Side.VENDOR).canReturn()).isFalse();
        assertThatThrownBy(() -> service.returned(id, new Return(true, List.of()))).hasMessageContaining("start code");
        assertThatThrownBy(() -> add(Side.VENDOR, R, "grill")).isInstanceOf(IllegalStateException.class);
        assertThat(b.getDepositStatus()).isEqualTo("HELD");
        start();
        assertThat(service.view(id, Side.VENDOR).canReturn()).isTrue();
        b.setJobStartedAt(null);
        b.setEventDate(TODAY.minusDays(1));   // the code was never entered
        assertThat(service.view(id, Side.VENDOR).canReturn()).isTrue();
    }

    @Test
    void allFine_refundsEverything_once() {
        start();
        assertThatThrownBy(() -> service.returned(id, new Return(false, List.of()))).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.returned(id, new Return(true, List.of())).depositStatus()).isEqualTo("REFUND_REQUESTED");
        assertThat(b.getDepositRefundPaise()).isEqualTo(500_000);
        assertThatThrownBy(() -> service.returned(id, new Return(true, List.of()))).hasMessageContaining("already confirmed");
        verify(kafka, times(1)).send(eq("event.booking.refund.requested"), any(), any());
    }

    @Test
    void damageNeedsPhotosFromBothTimes_aMissingPieceDoesNot() {
        start();
        assertThatThrownBy(() -> claim(line("grill", "BROKEN", 100_000))).hasMessageContaining("no delivery photos");
        add(Side.CUSTOMER, D, "grill");
        assertThatThrownBy(() -> claim(line("grill", "BROKEN", 100_000))).hasMessageContaining("no delivery photos");
        b.setJobStartedAt(null);
        add(Side.VENDOR, D, "grill");
        start();
        assertThatThrownBy(() -> claim(line("grill", "BROKEN", 100_000))).hasMessageContaining("photo of the damage");
        add(Side.VENDOR, R, "grill");
        assertThatThrownBy(() -> claim(line("grill", "NOT_WORKING", 100_000))).hasMessageContaining("not recorded as working");
        assertThatThrownBy(() -> claim(line("grill", "BROKEN", 300_000), line("tandoor", "MISSING", 300_000))).hasMessageContaining("more than the deposit");
        assertThatThrownBy(() -> claim(line("grill", "BROKEN", -5))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> claim(line("grill", "BROKEN", 100), line("grill", "BROKEN", 100))).hasMessageContaining("twice");
        assertThat(b.getDepositStatus()).isEqualTo("HELD");

        RentalView v = claim(line("grill", "BROKEN", 100_000), line("tandoor", "MISSING", 50_000));
        assertThat(v.claim().amountPaise()).isEqualTo(150_000);
        assertThat(v.claim().lines()).extracting(ClaimLine::label).containsExactly("Grill", "Tandoor");   // our names, not the browser's
        assertThat(b.getDepositStatus()).isEqualTo("CLAIMED");
        verify(kafka, never()).send(eq("event.booking.refund.requested"), any(), any());
        verify(kafka).send(eq("event.booking.reminder"), any(), argThat(j -> j.contains("DAMAGE_CLAIM") && j.contains("\"claimPaise\":150000")));
        assertThatThrownBy(() -> add(Side.VENDOR, R, "grill")).isInstanceOf(IllegalStateException.class);   // the vendor's evidence is fixed
        add(Side.CUSTOMER, R, "grill");
        assertThatThrownBy(() -> service.returned(id, new Return(true, List.of()))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void agreeing_paysTheVendorAndRefundsTheRest() {
        start();
        claim(line("tandoor", "MISSING", 150_000));
        RentalView v = service.answer(id, true, null);
        assertThat(v.claim().status()).isEqualTo("AGREED");
        assertThat(b.getDepositKeptPaise()).isEqualTo(150_000);
        assertThat(b.getDepositRefundPaise()).isEqualTo(350_000);
        assertThat(b.getDepositKeptReason()).isEqualTo("Tandoor missing: Burner cracked");
        assertThatThrownBy(() -> service.answer(id, false, "changed my mind")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void disagreeing_leavesItToAnAdmin() {
        start();
        claim(line("tandoor", "MISSING", 150_000));
        assertThatThrownBy(() -> service.decide(UUID.randomUUID(), id, 0L, "too early to say")).hasMessageContaining("can still answer");
        assertThatThrownBy(() -> service.answer(id, false, " ")).hasMessageContaining("why");
        assertThat(service.answer(id, false, "It was handed back").claim().status()).isEqualTo("DISPUTED");
        assertThat(b.getDepositStatus()).isEqualTo("CLAIMED");
        assertThat(service.view(id, Side.ADMIN).canDecide()).isTrue();
        assertThat(service.view(id, Side.VENDOR).canDecide()).isFalse();
        assertThatThrownBy(() -> service.decide(UUID.randomUUID(), id, 150_001L, "more than asked")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.decide(UUID.randomUUID(), id, 0L, "")).isInstanceOf(IllegalArgumentException.class);
        service.decide(UUID.randomUUID(), id, 0L, "Photos show both pieces");
        assertThat(b.getDepositRefundPaise()).isEqualTo(500_000);
        assertThat(b.getDepositKeptPaise()).isZero();
        assertThatThrownBy(() -> service.decide(UUID.randomUUID(), id, 100L, "once more please")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void noAnswer_goesToTheTeam_notToTheVendor() {
        start();
        claim(line("tandoor", "MISSING", 150_000));
        when(checkRepo.findByClaimStatusAndAnswerByBefore(eq("WAITING"), any())).thenReturn(List.of(check));
        when(checkRepo.closeUnanswered(id)).thenReturn(1, 0);
        service.closeUnanswered();
        service.closeUnanswered();
        verify(kafka, times(1)).send(eq("event.booking.reminder"), any(), argThat(j -> j.contains("DAMAGE_REVIEW")));
        assertThat(b.getDepositStatus()).isEqualTo("CLAIMED");
    }

    @Test
    void unpaidCancelledAndOtherBookingsHaveNothingToPhotograph() {
        b.setDepositStatus("UNPAID");
        assertThatThrownBy(() -> add(Side.VENDOR, D, "grill")).isInstanceOf(IllegalStateException.class);
        b.setDepositStatus("HELD");
        b.setStatus(EventBookingStatus.CANCELLED);
        assertThatThrownBy(() -> add(Side.VENDOR, D, "grill")).isInstanceOf(IllegalStateException.class);
        verify(store, never()).store(any(), any());
        b.setEventType("PANDIT_PUJA"); b.setDepositPaise(null); b.setMenuDescription("{\"type\":\"PANDIT_PUJA\"}");
        assertThatThrownBy(() -> service.view(id, Side.VENDOR)).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void aRentalWithoutDeposit_canHavePhotosButNoClaim() {
        b.setDepositPaise(null); b.setDepositStatus(null);
        assertThat(add(Side.VENDOR, D, "grill").canReturn()).isFalse();
        assertThatThrownBy(() -> claim(line("tandoor", "MISSING", 100))).hasMessageContaining("no deposit");
    }
}
