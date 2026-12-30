package com.safar.services.service;

import com.safar.services.entity.*;
import com.safar.services.entity.enums.*;
import com.safar.services.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** A cook is a vendor like the others: listing, page and event assignment stay in step. */
class CookVendorServiceTest {

    final ChefProfileRepository cooks = mock(ChefProfileRepository.class);
    final PartnerVendorRepository vendors = mock(PartnerVendorRepository.class);
    final ServiceListingRepository listings = mock(ServiceListingRepository.class);
    final EventBookingVendorRepository assignments = mock(EventBookingVendorRepository.class);
    final VendorAssignmentNotifier notifier = mock(VendorAssignmentNotifier.class);
    final VendorJobLinkService jobLinks = mock(VendorJobLinkService.class);
    final UserClient users = mock(UserClient.class);
    final EventBookingStaffRepository team = mock(EventBookingStaffRepository.class);
    final CookVendorService service = new CookVendorService(cooks, vendors, listings, assignments, notifier, jobLinks, users, team, mock(VendorCommission.class));

    final UUID user = UUID.randomUUID();
    final CookAttributes l = new CookAttributes();
    final ChefProfile cook = ChefProfile.builder().id(UUID.randomUUID()).userId(user).name("Sunita").city("Pune")
            .verificationStatus(VerificationStatus.VERIFIED).build();
    final EventBooking b = new EventBooking();

    @BeforeEach
    void setUp() {
        l.setId(UUID.randomUUID());
        l.setVendorUserId(user);
        l.setBusinessName("Sunita Home Kitchen");
        l.setHomeCity("Pune");
        l.setCuisines(List.of("BENGALI", "JAIN"));
        l.setDailyRateRupees(800);
        l.setStatus(ServiceListingStatus.VERIFIED);
        b.setId(UUID.randomUUID());
        b.setStatus(EventBookingStatus.ADVANCE_PAID);
        b.setChefId(cook.getId());
        b.setChefEarningsPaise(500_000L);
        when(cooks.save(any())).thenAnswer(i -> {
            ChefProfile p = i.getArgument(0);
            if (p.getId() == null) p.setId(UUID.randomUUID());
            return p;
        });
        when(vendors.save(any())).thenAnswer(i -> {
            PartnerVendor v = i.getArgument(0);
            if (v.getId() == null) v.setId(UUID.randomUUID());
            return v;
        });
        when(assignments.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        when(assignments.findFirstByEventBookingIdAndStatusNot(any(), any())).thenReturn(Optional.empty());
        when(cooks.findById(cook.getId())).thenReturn(Optional.of(cook));
        when(cooks.findByPhone(any())).thenReturn(Optional.empty());
    }

    @Test
    void approvalMakesTheCookPage_andATakenPhoneDoesNotBlockIt() {
        when(cooks.findByUserId(user)).thenReturn(Optional.empty());
        when(users.getUser(user)).thenReturn(new UserClient.UserInfo("a@b.test", "S", "+919800000001"));
        when(cooks.findByPhone("+919800000001")).thenReturn(Optional.of(new ChefProfile()));
        service.approved(l);
        verify(cooks).save(argThat(p -> p.getName().equals("Sunita Home Kitchen") && p.getDailyRatePaise() == 80_000L
                && p.getCuisines().equals("BENGALI,JAIN") && p.getPhone() == null && p.getChefType() == ChefType.DOMESTIC
                && p.getVerificationStatus() == VerificationStatus.VERIFIED && p.getAvailable()));
        assertThat(l.getChefProfileId()).isNotNull();
    }

    @Test
    void approvalKeepsAnExistingCooksPage_andWhatWasNotFilledIn() {
        cook.setMonthlyRatePaise(2_000_000L);
        cook.setRating(4.5);
        when(cooks.findByUserId(user)).thenReturn(Optional.of(cook));
        service.approved(l);
        assertThat(l.getChefProfileId()).isEqualTo(cook.getId());
        assertThat(cook.getMonthlyRatePaise()).isEqualTo(2_000_000L);
        assertThat(cook.getRating()).isEqualTo(4.5);
    }

    @Test
    void pausedAndSuspendedListingsTakeThePageOffline_andResumingDoesNotLiftASuspension() {
        l.setChefProfileId(cook.getId());
        l.setStatus(ServiceListingStatus.PAUSED);
        service.statusChanged(l);
        assertThat(cook.getAvailable()).isFalse();
        l.setStatus(ServiceListingStatus.VERIFIED);
        service.statusChanged(l);
        assertThat(cook.getAvailable()).isTrue();
        l.setStatus(ServiceListingStatus.SUSPENDED);
        service.statusChanged(l);
        l.setStatus(ServiceListingStatus.VERIFIED);
        service.statusChanged(l);
        assertThat(cook.getAvailable()).isFalse();
    }

    @Test
    void newRatesOnThePageReachTheListing() {
        l.setChefProfileId(cook.getId());
        cook.setDailyRatePaise(95_000L);
        cook.setCuisines("KERALA, VEGAN");
        when(listings.findByVendorUserId(user)).thenReturn(List.of(new PanditAttributes(), l));
        service.pageChanged(cook);
        assertThat(l.getDailyRateRupees()).isEqualTo(950);
        assertThat(l.getCuisines()).containsExactly("KERALA", "VEGAN");
        assertThatThrownBy(() -> service.requireNoOtherListing(user)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void assigningACookReplacesThePreviousOne_andTellsTheNewOne() {
        EventBookingVendor old = EventBookingVendor.builder().vendorId(UUID.randomUUID()).status(VendorAssignmentStatus.CONFIRMED).build();
        when(assignments.findFirstByEventBookingIdAndStatusNot(b.getId(), VendorAssignmentStatus.CANCELLED)).thenReturn(Optional.of(old));
        service.assignedByTeam(b, cook);
        assertThat(old.getStatus()).isEqualTo(VendorAssignmentStatus.CANCELLED);
        verify(team).deleteByBookingId(b.getId());
        verify(assignments).saveAndFlush(argThat(a -> a.getStatus() == VendorAssignmentStatus.ASSIGNED && a.getPayoutPaise() == 500_000L));
        verify(notifier).publishAssigned(any(), any(), eq(b), any());
    }

    @Test
    void aDeliveredJobKeepsItsCook_andAClosedBookingGetsNoAssignment() {
        EventBookingVendor done = EventBookingVendor.builder().vendorId(UUID.randomUUID()).status(VendorAssignmentStatus.DELIVERED).build();
        when(assignments.findFirstByEventBookingIdAndStatusNot(b.getId(), VendorAssignmentStatus.CANCELLED)).thenReturn(Optional.of(done));
        assertThatThrownBy(() -> service.assignedByTeam(b, cook)).isInstanceOf(IllegalStateException.class);
        b.setStatus(EventBookingStatus.COMPLETED);
        service.assignedByTeam(b, cook);
        verify(assignments, never()).saveAndFlush(any());
    }

    @Test
    void aCookWhoSentThePriceHasAlreadySaidYes() {
        service.advancePaid(b);
        verify(assignments).saveAndFlush(argThat(a -> a.getStatus() == VendorAssignmentStatus.CONFIRMED));
        verifyNoInteractions(notifier);
        b.setChefId(null);
        service.advancePaid(b);
        verify(assignments, times(1)).saveAndFlush(any());
    }

    @Test
    void onlyACookLeavingTheJobTakesTheCooksNameOff() {
        assertThat(CookVendorService.removeCook(b, PartnerVendor.builder().serviceType(VendorServiceType.EVENT_DECOR).build())).isFalse();
        assertThat(b.getChefId()).isNotNull();
        assertThat(CookVendorService.removeCook(b, PartnerVendor.builder().serviceType(VendorServiceType.COOK).build())).isTrue();
        assertThat(b.getChefId()).isNull();
    }
}
