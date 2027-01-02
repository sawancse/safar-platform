package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.*;
import com.safar.services.entity.enums.*;
import com.safar.services.privacy.ContactAccess;
import com.safar.services.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** A cook-at-home booking is a vendor job: link, answer, start code and payout. Real services, faked database. */
@SuppressWarnings("unchecked")
class CookHomeJobsTest {

    final ChefBookingRepository bookings = mock(ChefBookingRepository.class);
    final ChefProfileRepository cooks = mock(ChefProfileRepository.class);
    final PartnerVendorRepository vendors = mock(PartnerVendorRepository.class);
    final EventBookingRepository events = mock(EventBookingRepository.class);
    final EventBookingVendorRepository rows = mock(EventBookingVendorRepository.class);
    final VendorAssignmentNotifier notifier = mock(VendorAssignmentNotifier.class);
    final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    final ChefMenuRepository menus = mock(ChefMenuRepository.class);
    final UserClient users = mock(UserClient.class);
    final FixedPriceService prices = mock(FixedPriceService.class);
    final CookHomeJobs jobs = new CookHomeJobs(bookings, cooks, kafka, new ObjectMapper(), users);
    final VendorJobLinkService links = new VendorJobLinkService(rows, events, vendors,
            new ContactAccess(events, bookings, cooks, vendors, rows, true), notifier, jobs);
    final CookVendorService cookVendors = new CookVendorService(cooks, vendors, mock(ServiceListingRepository.class), rows,
            notifier, links, users, mock(EventBookingStaffRepository.class), mock(VendorCommission.class));
    final ChefBookingService service = new ChefBookingService(bookings, null, cooks, menus, kafka,
            mock(PaymentClient.class), prices, mock(CancellationRefundService.class), cookVendors, jobs);

    final UUID customer = UUID.randomUUID();
    final ChefProfile sunita = cook("Sunita"), asha = cook("Asha");
    EventBookingVendor row;   // the latest one
    ChefBooking b;

    static ChefProfile cook(String name) {
        return ChefProfile.builder().id(UUID.randomUUID()).userId(UUID.randomUUID()).name(name).available(true).totalBookings(0)
                .dailyRatePaise(80_000L).monthlyRatePaise(1_500_000L).verificationStatus(VerificationStatus.VERIFIED).build();
    }

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(links, "webUrl", "https://example.test");
        b = ChefBooking.builder().id(UUID.randomUUID()).bookingRef("SC-1").customerId(customer).customerName("Ravi \"R\" Das")
                .chefId(sunita.getId()).chefName("Sunita").serviceType(ServiceType.DAILY).mealType(MealType.LUNCH)
                .serviceDate(LocalDate.now(ZoneId.of("Asia/Kolkata"))).serviceTime("00:01").address("Main Road 5").city("Pune")
                .totalAmountPaise(80_000L).platformFeePaise(12_000L).chefEarningsPaise(68_000L).advanceAmountPaise(8_000L)
                .balanceAmountPaise(72_000L).paymentStatus("UNPAID").status(ChefBookingStatus.PENDING_PAYMENT).build();
        when(bookings.findById(b.getId())).thenReturn(Optional.of(b));
        when(bookings.save(any())).thenAnswer(i -> i.getArgument(0));
        for (ChefProfile c : List.of(sunita, asha)) {
            when(cooks.findById(c.getId())).thenReturn(Optional.of(c));
            when(cooks.findByUserId(c.getUserId())).thenReturn(Optional.of(c));
            PartnerVendor v = PartnerVendor.builder().id(UUID.randomUUID()).userId(c.getUserId()).businessName(c.getName())
                    .serviceType(VendorServiceType.COOK).jobsCompleted(0).build();
            when(vendors.findAllByUserId(c.getUserId())).thenReturn(List.of(v));
            when(vendors.findById(v.getId())).thenReturn(Optional.of(v));
        }
        when(rows.saveAndFlush(any())).thenAnswer(i -> {
            EventBookingVendor a = i.getArgument(0);
            if (a.getId() == null) a.setId(UUID.randomUUID());
            return row = a;
        });
        when(rows.save(any())).thenAnswer(i -> i.getArgument(0));
        when(rows.findFirstByEventBookingIdAndStatusNot(eq(b.getId()), any())).thenAnswer(i -> active());
        when(rows.findByJobToken(any())).thenAnswer(i -> Optional.ofNullable(row).filter(r -> i.getArgument(0).equals(r.getJobToken())));
        when(rows.accept(any(), any())).thenAnswer(i -> {
            if (row.getStatus() != VendorAssignmentStatus.ASSIGNED) return 0;
            row.setStatus(VendorAssignmentStatus.CONFIRMED);
            return 1;
        });
        when(rows.decline(any(), any(), any())).thenAnswer(i -> {
            row.setStatus(VendorAssignmentStatus.CANCELLED);
            return 1;
        });
        when(rows.useCodeAttempt(any(), anyInt())).thenReturn(1);
        when(users.getUser(customer)).thenReturn(new UserClient.UserInfo("", "Ravi", "9000000000"));
    }

    Optional<EventBookingVendor> active() {
        return Optional.ofNullable(row).filter(r -> r.getStatus() != VendorAssignmentStatus.CANCELLED);
    }

    void pay() { service.recordAdvancePayment(b, "order_1", "pay_1"); }

    @Test
    void theAdvanceMakesItAJob_andTheYesGivesTheCustomerAStartCode() {
        assertThat(row).isNull();
        pay();
        assertThat(row.getStatus()).isEqualTo(VendorAssignmentStatus.ASSIGNED);
        assertThat(row.getPayoutPaise()).isEqualTo(68_000L);
        verify(notifier).publishAssigned(any(), any(), any(), argThat(j -> j != null && j.url().contains("/job/")));

        var view = links.view(row.getJobToken());
        assertThat(view.canAnswer()).isTrue();
        assertThat(view.canShare()).isFalse();   // no start or map before the yes
        assertThat(view.customerPhone()).isEqualTo("9000000000");
        assertThat(view.address()).isEqualTo("Main Road 5");

        assertThat(links.accept(row.getJobToken()).accepted()).isTrue();
        assertThat(b.getStatus()).isEqualTo(ChefBookingStatus.CONFIRMED);
        assertThat(b.getStartJobOtp()).matches("\\d{4}");
        verify(kafka).send(eq("chef.booking.confirmed"), anyString(), contains(sunita.getUserId().toString()));

        links.start(row.getJobToken(), b.getStartJobOtp());
        assertThat(b.getStatus()).isEqualTo(ChefBookingStatus.IN_PROGRESS);
        new JobCompletion(links, null, service, events).finish(row.getJobToken());
        assertThat(b.getStatus()).isEqualTo(ChefBookingStatus.COMPLETED);
        assertThat(sunita.getTotalBookings()).isEqualTo(1);
        verify(kafka).send(eq("chef.booking.completed"), anyString(), anyString());
        assertThat(row.getStatus()).isEqualTo(VendorAssignmentStatus.DELIVERED);
        assertThat(row.getPayoutStatus()).isEqualTo("PENDING");
    }

    @Test
    void aCookWhoCantComeIsTakenOff_andTheNextCookHasToSayYes() {
        pay();
        links.accept(row.getJobToken());
        String code = b.getStartJobOtp(), token = row.getJobToken();
        links.decline(token, "Ill");
        assertThat(b.getChefId()).isNull();
        assertThat(b.getStatus()).isEqualTo(ChefBookingStatus.PENDING);
        assertThat(b.getRazorpayPaymentId()).isEqualTo("pay_1");
        verify(notifier).publishDeclined(any(), any(), eq("Ill"), eq(true));
        assertThatThrownBy(() -> links.view(token)).isInstanceOf(VendorJobLinkService.JobLinkException.class);
        assertThatThrownBy(() -> service.confirmBooking(sunita.getUserId(), b.getId())).isInstanceOf(IllegalArgumentException.class);

        service.adminAssignChef(b.getId(), asha.getId());
        assertThat(row.getStatus()).isEqualTo(VendorAssignmentStatus.ASSIGNED);
        assertThat(b.getStatus()).isEqualTo(ChefBookingStatus.PENDING);
        service.confirmBooking(asha.getUserId(), b.getId());   // the old button gives the same result
        assertThat(row.getStatus()).isEqualTo(VendorAssignmentStatus.CONFIRMED);
        assertThat(b.getStatus()).isEqualTo(ChefBookingStatus.CONFIRMED);
        assertThat(code).isNotNull();
    }

    @Test
    void cancellingClosesTheJob_andAStartedJobKeepsItsCook() {
        pay();
        service.cancelBooking(customer, b.getId(), "Plan \"changed\"");
        assertThat(row.getStatus()).isEqualTo(VendorAssignmentStatus.CANCELLED);
        verify(kafka).send(eq("chef.booking.cancelled"), anyString(), contains("Plan \\\"changed\\\""));
        assertThatThrownBy(() -> service.adminAssignChef(b.getId(), asha.getId())).hasMessageContaining("closed");
        b.setStatus(ChefBookingStatus.IN_PROGRESS);
        b.setJobStartedAt(java.time.OffsetDateTime.now());
        assertThatThrownBy(() -> service.adminAssignChef(b.getId(), asha.getId())).hasMessageContaining("already started");
        assertThatThrownBy(() -> jobs.release(b.getId())).hasMessageContaining("already started");
    }

    @Test
    void theCookIsOnlyToldOnceTheCustomerHasPaid() throws Exception {
        assertThat(jobs.eventJson(b, null, 0)).doesNotContain("chefUserId").contains("Ravi \\\"R\\\" Das");
        b.setPaymentStatus("ADVANCE_PAID");
        assertThat(jobs.eventJson(b, null, 0)).contains("\"chefUserId\":\"" + sunita.getUserId());
    }

    @Test
    void aMonthCostsTheMonthlyRate_andItsLinkStaysOpenAllMonth() {
        var req = new com.safar.services.dto.CreateChefBookingRequest(sunita.getId(), "MONTHLY", null, LocalDate.now(), "", 3, 1, null,
                null, "x", "Pune", null, null, "Ravi", null, null, null);
        assertThat(service.createBooking(customer, req).getTotalAmountPaise()).isEqualTo(1_500_000L);
        var daily = new com.safar.services.dto.CreateChefBookingRequest(sunita.getId(), "DAILY", "LUNCH", LocalDate.now(), "12:00", 3, 2, null,
                null, "x", "Pune", null, null, "Ravi", null, null, null);
        assertThat(service.createBooking(customer, daily).getTotalAmountPaise()).isEqualTo(160_000L);

        b.setServiceType(ServiceType.MONTHLY);
        pay();
        links.accept(row.getJobToken());
        b.setServiceDate(LocalDate.now().minusDays(20));
        assertThat(links.view(row.getJobToken()).accepted()).isTrue();
        b.setServiceDate(LocalDate.now().minusDays(40));
        assertThatThrownBy(() -> links.view(row.getJobToken())).isInstanceOf(VendorJobLinkService.JobLinkException.class);
    }

    private com.safar.services.dto.CreateSubscriptionRequest plan(LocalDate start, String address) {
        return new com.safar.services.dto.CreateSubscriptionRequest(sunita.getId(), "Full Day", 2, "Lunch, Dinner", "Mon-Sat", start,
                address, "Pune", null, null, "No garlic", "Jain", "Ravi", 4);
    }

    @Test
    void subscribingMakesAOneMonthBookingThatWaitsForTheAdvance() {
        var plans = new ChefSubscriptionService(mock(ChefSubscriptionRepository.class), cooks, service);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        ChefBooking p = plans.createSubscription(customer, plan(today, "Main Road 5"));
        assertThat(p.getStatus()).isEqualTo(ChefBookingStatus.PENDING_PAYMENT);
        assertThat(p.getServiceType()).isEqualTo(ServiceType.MONTHLY);
        assertThat(p.getTotalAmountPaise()).isEqualTo(1_500_000L);   // the cook's own price: the request has no price any more
        assertThat(p.getAdvanceAmountPaise()).isEqualTo(150_000L);
        assertThat(p.getSpecialRequests()).isEqualTo("Monthly plan: Full Day, 2 meals a day, Mon-Sat, Lunch, Dinner. Food: Jain. No garlic");
        assertThat(row).isNull();   // no job for the cook before the payment
        assertThatThrownBy(() -> plans.createSubscription(customer, plan(today.minusDays(1), "x"))).hasMessageContaining("start date");
        assertThatThrownBy(() -> plans.createSubscription(customer, plan(today, " "))).hasMessageContaining("address");
        sunita.setMonthlyRatePaise(null);
        assertThatThrownBy(() -> plans.createSubscription(customer, plan(today, "x"))).hasMessageContaining("monthly rate");
    }

    @Test
    void anotherCooksMenuOrZeroGuestsCannotLowerThePrice() {
        UUID menu = UUID.randomUUID();
        when(menus.findById(menu)).thenReturn(Optional.of(ChefMenu.builder().id(menu).chefId(asha.getId()).name("Cheap").pricePerPlatePaise(100L).build()));
        var other = new com.safar.services.dto.CreateChefBookingRequest(sunita.getId(), "DAILY", "LUNCH", LocalDate.now(), "12:00", 1, 1, menu,
                null, "x", "Pune", null, null, "Ravi", null, null, null);
        assertThatThrownBy(() -> service.createBooking(customer, other)).hasMessageContaining("Menu not found");
        var month = new com.safar.services.dto.CreateChefBookingRequest(asha.getId(), "MONTHLY", null, LocalDate.now(), "", 1, 1, menu,
                null, "x", "Pune", null, null, "Ravi", null, null, null);
        assertThat(service.createBooking(customer, month).getTotalAmountPaise()).isEqualTo(1_500_000L);
        var none = new com.safar.services.dto.CreateChefBookingRequest(sunita.getId(), "DAILY", "LUNCH", LocalDate.now(), "12:00", 1, 0, null,
                null, "x", "Pune", null, null, "Ravi", null, null, null);
        assertThatThrownBy(() -> service.createBooking(customer, none)).hasMessageContaining("at least 1");
    }

    @Test
    void aMonthIsOnlyFinishedInItsLastDays_andTwoChangesKeepThePaidAdvance() {
        pay();
        var twice = new com.safar.services.dto.ModifyChefBookingRequest(null, null, null, 2, null, null, null, null, null, null, null, null);
        var thrice = new com.safar.services.dto.ModifyChefBookingRequest(null, null, null, 3, null, null, null, null, null, null, null, null);
        service.modifyBooking(customer, b.getId(), twice);
        assertThat(service.modifyBooking(customer, b.getId(), thrice).getBalanceAmountPaise()).isEqualTo(240_000L - 8_000L);

        b.setServiceType(ServiceType.MONTHLY);
        b.setStatus(ChefBookingStatus.IN_PROGRESS);
        assertThatThrownBy(() -> service.completeBooking(sunita.getUserId(), b.getId())).hasMessageContaining("not over yet");
        b.setServiceDate(LocalDate.now().minusDays(29));
        service.completeBooking(sunita.getUserId(), b.getId());
        assertThat(b.getStatus()).isEqualTo(ChefBookingStatus.COMPLETED);
    }
}
