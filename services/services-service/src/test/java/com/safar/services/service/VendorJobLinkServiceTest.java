package com.safar.services.service;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.entity.enums.VendorServiceType;
import com.safar.services.privacy.ContactAccess;
import com.safar.services.repository.*;
import com.safar.services.service.VendorJobLinkService.JobLinkException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** The vendor's job page that opens without a login. */
class VendorJobLinkServiceTest {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final String TOKEN = "abcdefghijklmnopqrstuvwxyz012345";

    private final EventBookingVendorRepository assignments = mock(EventBookingVendorRepository.class);
    private final EventBookingRepository bookings = mock(EventBookingRepository.class);
    private final PartnerVendorRepository vendors = mock(PartnerVendorRepository.class);
    private final VendorAssignmentNotifier told = mock(VendorAssignmentNotifier.class);
    private final CookHomeJobs homeJobs = mock(CookHomeJobs.class);
    private final VendorJobLinkService service = new VendorJobLinkService(assignments, bookings, vendors,
            new ContactAccess(bookings, mock(ChefBookingRepository.class), mock(ChefProfileRepository.class), vendors, assignments, true), told, homeJobs);

    private final UUID bookingId = UUID.randomUUID();
    private EventBooking b;
    private EventBookingVendor a;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "webUrl", "https://example.test");
        ZonedDateTime soon = ZonedDateTime.now(INDIA).plusHours(1);
        b = new EventBooking();
        b.setId(bookingId);
        b.setBookingRef("SE-1");
        b.setStatus(EventBookingStatus.ADVANCE_PAID);
        b.setAdvanceRazorpayPaymentId("pay_1");
        b.setStartJobOtp("4321");
        b.setCustomerName("Asha");
        b.setCustomerPhone("9000000000");
        b.setVenueAddress("Main Road 5");
        b.setCity("Tribeniganj");
        at(soon);
        a = EventBookingVendor.builder().id(UUID.randomUUID()).eventBookingId(bookingId).vendorId(UUID.randomUUID())
                .status(VendorAssignmentStatus.ASSIGNED).payoutPaise(351_050L).jobToken(TOKEN).build();
        PartnerVendor v = PartnerVendor.builder().id(a.getVendorId()).serviceType(VendorServiceType.PANDIT_PUJA)
                .businessName("Puja Seva").ownerName("Ravi").phone("9811111111").whatsapp("9822222222").build();
        when(assignments.findByJobToken(TOKEN)).thenReturn(Optional.of(a));
        when(assignments.findById(a.getId())).thenReturn(Optional.of(a));
        when(assignments.useCodeAttempt(any(), anyInt())).thenReturn(1);
        when(bookings.findById(bookingId)).thenReturn(Optional.of(b));
        when(vendors.findById(a.getVendorId())).thenReturn(Optional.of(v));
        when(assignments.accept(eq(a.getId()), any())).thenAnswer(i -> {
            if (a.getStatus() != VendorAssignmentStatus.ASSIGNED) return 0;
            a.setStatus(VendorAssignmentStatus.CONFIRMED);
            return 1;
        });
        when(assignments.decline(eq(a.getId()), any(), any())).thenAnswer(i -> {
            if (a.getStatus() == VendorAssignmentStatus.CANCELLED) return 0;
            a.setStatus(VendorAssignmentStatus.CANCELLED);
            return 1;
        });
    }

    private void at(ZonedDateTime when) {
        b.setEventDate(when.toLocalDate());
        b.setEventTime(when.format(DateTimeFormatter.ofPattern("HH:mm")));
    }

    private static void refused(HttpStatus status, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(JobLinkException.class, e -> assertThat(e.status()).isEqualTo(status));
    }

    @Test
    void adminGetsOneSecretLink_andTheMessageHasNoPrivateDetails() {
        a.setJobToken(null);
        var link = service.linkFor(bookingId, a.getId());
        assertThat(a.getJobToken()).hasSize(24);
        assertThat(link.url()).isEqualTo("https://example.test/job/" + a.getJobToken());
        assertThat(link.phone()).isEqualTo("9822222222");
        assertThat(link.message()).contains("SE-1", "Tribeniganj", link.url())
                .doesNotContain("9000000000", "Main Road", "4321", "Asha");
        assertThat(service.linkFor(bookingId, a.getId()).url()).isEqualTo(link.url());
        refused(HttpStatus.NOT_FOUND, () -> service.linkFor(UUID.randomUUID(), a.getId()));
    }

    @Test
    void contactShowsOnlyWhenPaid_andTheStartCodeNever() {
        var paid = service.view(TOKEN);
        assertThat(paid.customerPhone()).isEqualTo("9000000000");
        assertThat(paid.address()).isEqualTo("Main Road 5");
        assertThat(paid.toString()).doesNotContain("4321");
        b.setAdvanceRazorpayPaymentId(null);
        assertThat(service.view(TOKEN).customerPhone()).isNull();
        assertThat(service.view(TOKEN).address()).isNull();
    }

    @Test
    void theLinkDiesWhenReplacedDeliveredCancelledOrLongPast() {
        refused(HttpStatus.NOT_FOUND, () -> service.view("someOtherTokenThatDoesNotExist12"));
        refused(HttpStatus.NOT_FOUND, () -> service.view(""));
        for (var s : new VendorAssignmentStatus[]{VendorAssignmentStatus.CANCELLED, VendorAssignmentStatus.DELIVERED}) {
            a.setStatus(s);
            refused(HttpStatus.NOT_FOUND, () -> service.view(TOKEN));
        }
        a.setStatus(VendorAssignmentStatus.CONFIRMED);
        service.view(TOKEN);
        for (var s : new EventBookingStatus[]{EventBookingStatus.CANCELLED, EventBookingStatus.COMPLETED}) {
            b.setStatus(s);
            refused(HttpStatus.NOT_FOUND, () -> service.updateLocation(TOKEN, 26.1, 86.9));
        }
        b.setStatus(EventBookingStatus.ADVANCE_PAID);
        b.setEventDate(LocalDate.now(INDIA).minusDays(5));
        refused(HttpStatus.NOT_FOUND, () -> service.view(TOKEN));
        refused(HttpStatus.CONFLICT, () -> service.linkFor(bookingId, a.getId()));
    }

    @Test
    void aRentalLinkStaysOpenUntilTheDepositIsSettled_andOnlyForRentals() {
        refused(HttpStatus.NOT_FOUND, () -> service.rentalBooking(TOKEN));   // a puja has nothing to return
        b.setEventType("APPLIANCE_RENTAL");
        b.setDepositPaise(100_000L);
        b.setDepositStatus("HELD");
        b.setStatus(EventBookingStatus.COMPLETED);
        a.setStatus(VendorAssignmentStatus.DELIVERED);
        b.setEventDate(LocalDate.now(INDIA).minusDays(9));
        assertThat(service.rentalBooking(TOKEN)).isEqualTo(bookingId);
        a.setStatus(VendorAssignmentStatus.CANCELLED);   // given to someone else
        refused(HttpStatus.NOT_FOUND, () -> service.rentalBooking(TOKEN));
        a.setStatus(VendorAssignmentStatus.DELIVERED);
        b.setDepositStatus("REFUNDED");
        refused(HttpStatus.NOT_FOUND, () -> service.rentalBooking(TOKEN));
    }

    @Test
    void locationReachesTheBooking_butNotDaysBefore() {
        service.updateLocation(TOKEN, 26.1, 86.9);
        assertThat(b.getChefLat()).isEqualTo(26.1);
        assertThat(b.getChefLng()).isEqualTo(86.9);
        assertThat(b.getLocationUpdatedAt()).isNotNull();
        assertThat(b.getStatus()).isEqualTo(EventBookingStatus.ADVANCE_PAID);
        refused(HttpStatus.BAD_REQUEST, () -> service.updateLocation(TOKEN, 126.1, 86.9));
        refused(HttpStatus.BAD_REQUEST, () -> service.updateLocation(TOKEN, Double.NaN, 86.9));
        refused(HttpStatus.BAD_REQUEST, () -> service.updateLocation(TOKEN, 0, 0));

        at(ZonedDateTime.now(INDIA).plusHours(7));
        assertThat(service.view(TOKEN).canShare()).isFalse();
        refused(HttpStatus.CONFLICT, () -> service.updateLocation(TOKEN, 26.1, 86.9));
    }

    @Test
    void aJobCannotBeStartedDaysBefore() {
        at(ZonedDateTime.now(INDIA).plusDays(3));
        assertThat(service.view(TOKEN).canStart()).isFalse();
        refused(HttpStatus.CONFLICT, () -> service.start(TOKEN, "4321"));
        assertThat(b.getStatus()).isEqualTo(EventBookingStatus.ADVANCE_PAID);
        verify(assignments, never()).useCodeAttempt(any(), anyInt());
    }

    @Test
    void onlyTheRightCodeStartsTheJob_andTriesRunOut() {
        refused(HttpStatus.BAD_REQUEST, () -> service.start(TOKEN, "1111"));
        refused(HttpStatus.BAD_REQUEST, () -> service.start(TOKEN, null));
        assertThat(b.getJobStartedAt()).isNull();
        when(assignments.useCodeAttempt(a.getId(), VendorJobLinkService.MAX_CODE_ATTEMPTS)).thenReturn(0);
        refused(HttpStatus.TOO_MANY_REQUESTS, () -> service.start(TOKEN, "4321"));
        when(assignments.useCodeAttempt(a.getId(), VendorJobLinkService.MAX_CODE_ATTEMPTS)).thenReturn(1);
        assertThat(service.start(TOKEN, " 4321 ").started()).isTrue();
        assertThat(b.getStatus()).isEqualTo(EventBookingStatus.IN_PROGRESS);
        service.start(TOKEN, "4321");
        verify(bookings, times(1)).save(b);
    }

    @Test
    void assigningTellsTheVendorWithTheLink_butNotForAPastBooking() {
        var notifier = mock(VendorAssignmentNotifier.class);
        var assign = new EventBookingVendorService(assignments, vendors, bookings, mock(PartnerVendorService.class),
                notifier, mock(ServiceListingRepository.class), mock(VendorRewardService.class), service, homeJobs, mock(VendorCommission.class));
        when(assignments.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        var req = new com.safar.services.dto.AssignVendorRequest(a.getVendorId(), 100_000L, null);
        assign.assign(bookingId, req);
        verify(notifier).publishAssigned(any(), any(), eq(b), argThat(j -> j != null && j.url().startsWith("https://example.test/job/")));
        b.setEventDate(LocalDate.now(INDIA).minusDays(9));
        assign.assign(bookingId, req);
        verify(notifier).publishAssigned(any(), any(), eq(b), isNull());
    }

    @Test
    void theVendorAccepts_andPressingTwiceIsFine() {
        assertThat(service.view(TOKEN).canAnswer()).isTrue();
        assertThat(service.view(TOKEN).accepted()).isFalse();
        assertThat(service.accept(TOKEN).accepted()).isTrue();
        assertThat(service.accept(TOKEN).accepted()).isTrue();
        verifyNoInteractions(told);
    }

    @Test
    void theVendorDeclines_withAReason_onceAndTheTeamIsTold() {
        refused(HttpStatus.BAD_REQUEST, () -> service.decline(TOKEN, "  "));
        service.accept(TOKEN);
        service.decline(TOKEN, " Van broke ");
        verify(assignments).decline(eq(a.getId()), eq("Vendor can't do it: Van broke"), any());
        verify(told).publishDeclined(any(), eq(b), eq("Van broke"), eq(true));
        refused(HttpStatus.NOT_FOUND, () -> service.decline(TOKEN, "again"));
        refused(HttpStatus.NOT_FOUND, () -> service.accept(TOKEN));
        verifyNoMoreInteractions(told);
    }

    @Test
    void noAnswerAfterTheStart_afterTheDay_orForAnOrderOnTheVendorsOwnPage() {
        b.setJobStartedAt(java.time.OffsetDateTime.now());
        refused(HttpStatus.CONFLICT, () -> service.decline(TOKEN, "late"));
        b.setJobStartedAt(null);
        b.setEventDate(LocalDate.now(INDIA).minusDays(1));
        refused(HttpStatus.CONFLICT, () -> service.accept(TOKEN));
        b.setEventDate(LocalDate.now(INDIA));
        a.setSource(EventBookingVendor.SOURCE_STOREFRONT);
        refused(HttpStatus.CONFLICT, () -> service.decline(TOKEN, "own page"));
        assertThat(a.getStatus()).isEqualTo(VendorAssignmentStatus.ASSIGNED);
        verifyNoInteractions(told);
    }

    @Test
    void onlyAStartedJobCanBeFinished() {
        assertThat(service.view(TOKEN).canFinish()).isFalse();
        refused(HttpStatus.CONFLICT, () -> service.finishable(TOKEN));
        b.setStatus(EventBookingStatus.IN_PROGRESS);
        assertThat(service.view(TOKEN).canFinish()).isTrue();
        assertThat(service.finishable(TOKEN)).isEqualTo(new VendorJobLinkService.Finishable(bookingId, false));
        b.setDepositPaise(30_000L);   // closes by itself after the return
        refused(HttpStatus.CONFLICT, () -> service.finishable(TOKEN));
        b.setDepositPaise(0L);
        b.setMenuDescription("{\"partnerQuote\":true}");   // driver without the final bill
        refused(HttpStatus.CONFLICT, () -> service.finishable(TOKEN));
        b.setMenuDescription(null);
        b.setEventType("MONTHLY_COOK");
        refused(HttpStatus.CONFLICT, () -> service.finishable(TOKEN));
        assertThat(VendorJobLinkService.canFinish(b, b.getEventDate().plusDays(27))).isTrue();
        b.setStatus(EventBookingStatus.COMPLETED);
        refused(HttpStatus.NOT_FOUND, () -> service.finishable(TOKEN));
        a.setStatus(VendorAssignmentStatus.CANCELLED);
        b.setStatus(EventBookingStatus.IN_PROGRESS);
        refused(HttpStatus.NOT_FOUND, () -> service.finishable(TOKEN));
    }

    @Test
    void ourTeamCanConfirmOnlyAJobThatWaitsForAnAnswer() {
        var assign = new EventBookingVendorService(assignments, vendors, bookings, mock(PartnerVendorService.class),
                told, mock(ServiceListingRepository.class), mock(VendorRewardService.class), service, homeJobs, mock(VendorCommission.class));
        when(assignments.save(any())).thenAnswer(i -> i.getArgument(0));
        assign.confirm(bookingId, a.getId());
        assertThat(a.getStatus()).isEqualTo(VendorAssignmentStatus.CONFIRMED);
        a.setStatus(VendorAssignmentStatus.CANCELLED);   // must not bring a cancelled vendor back
        assertThatThrownBy(() -> assign.confirm(bookingId, a.getId())).isInstanceOf(IllegalStateException.class);
    }
}
