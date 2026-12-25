package com.safar.services.privacy;

import com.safar.services.dto.VendorAssignmentResponse;
import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.ChefProfile;
import com.safar.services.entity.ChefSubscription;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.enums.ChefBookingStatus;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.ChefBookingRepository;
import com.safar.services.repository.ChefProfileRepository;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.PartnerVendorRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Every row of the contact table in the PRD, for service and cook bookings. */
class ContactAccessTest {

    private final EventBookingRepository events = mock(EventBookingRepository.class);
    private final ChefBookingRepository cookBookings = mock(ChefBookingRepository.class);
    private final ChefProfileRepository cooks = mock(ChefProfileRepository.class);
    private final PartnerVendorRepository vendors = mock(PartnerVendorRepository.class);
    private final EventBookingVendorRepository assignments = mock(EventBookingVendorRepository.class);
    private final ContactAccess contact = access(true);

    private final UUID customer = UUID.randomUUID();
    private final UUID vendor = UUID.randomUUID();
    private final UUID vendorRow = UUID.randomUUID();
    private final UUID cook = UUID.randomUUID();
    private final UUID chefId = UUID.randomUUID();
    private EventBooking b;

    private ContactAccess access(boolean showNumber) {
        return new ContactAccess(events, cookBookings, cooks, vendors, assignments, showNumber);
    }

    @BeforeEach
    void setUp() {
        b = EventBooking.builder().id(UUID.randomUUID()).customerId(customer).customerName("Ravi")
                .customerPhone("9000000001").customerEmail("ravi@example.com").venueAddress("12 Rose Street")
                .pincode("560087").city("Bangalore").locality("Varthur").startJobOtp("1234")
                .specialRequests("Call 98765 43210 first").status(EventBookingStatus.CONFIRMED)
                .menuDescription("{\"type\":\"LIVE_MUSIC\",\"listingId\":\"a1b2c3d4-9876-5432-1098-abcdefabcdef\","
                        + "\"note\":\"wa.me/919876543210\",\"total\":9876543210}").build();
        when(vendors.findAllByUserId(vendor)).thenReturn(List.of(PartnerVendor.builder().id(vendorRow).userId(vendor).build()));
        when(assignments.findByEventBookingIdOrderByCreatedAtDesc(b.getId())).thenReturn(List.of(assigned(VendorAssignmentStatus.CONFIRMED)));
        when(cooks.findById(chefId)).thenReturn(Optional.of(ChefProfile.builder().id(chefId).userId(cook).build()));
    }

    private EventBookingVendor assigned(VendorAssignmentStatus s) {
        return EventBookingVendor.builder().eventBookingId(b.getId()).vendorId(vendorRow).status(s).build();
    }

    private static Authentication login(UUID user, String role) {
        return new UsernamePasswordAuthenticationToken(user.toString(), null, List.of(new SimpleGrantedAuthority(role)));
    }

    private static Authentication login(UUID user) {
        return login(user, "ROLE_GUEST");
    }

    private void paid() {
        b.setAdvanceRazorpayPaymentId("pay_1");
        b.setStatus(EventBookingStatus.ADVANCE_PAID);
    }

    private static void assertClosed(EventBooking v) {
        assertThat(v.getCustomerPhone()).isNull();
        assertThat(v.getCustomerEmail()).isNull();
        assertThat(v.getVenueAddress()).isNull();
        assertThat(v.getPincode()).isNull();
        assertThat(v.getSpecialRequests()).doesNotContain("43210");
        assertThat(v.getMenuDescription()).doesNotContain("wa.me");
        assertThat(v.getCity()).isEqualTo("Bangalore");
        assertThat(v.getLocality()).isEqualTo("Varthur");
    }

    @Test
    void outsidersAndNobody_getNotFound() {
        assertThatThrownBy(() -> contact.view(b, login(UUID.randomUUID()))).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> contact.view(b, null)).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> contact.event(UUID.randomUUID())).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void vendorWhoseAssignmentEnded_isAnOutsider() {
        when(assignments.findByEventBookingIdOrderByCreatedAtDesc(b.getId())).thenReturn(List.of(assigned(VendorAssignmentStatus.CANCELLED)));
        assertThatThrownBy(() -> contact.view(b, login(vendor))).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void customerAndAdmin_seeTheWholeBooking() {
        assertThat(contact.view(b, login(customer)).getStartJobOtp()).isEqualTo("1234");
        assertThat(contact.view(b, login(UUID.randomUUID(), "ROLE_ADMIN")).getCustomerPhone()).isEqualTo("9000000001");
    }

    @Test
    void vendorBeforePayment_seesNoContact_evenIfTheStatusSaysPaid() {
        b.setStatus(EventBookingStatus.ADVANCE_PAID);
        EventBooking v = contact.view(b, login(vendor));
        assertClosed(v);
        assertThat(v.getCustomerName()).isEqualTo("Ravi");
        assertThat(v.getStartJobOtp()).isNull();
        assertThat(v.getMenuDescription()).contains("a1b2c3d4-9876-5432-1098-abcdefabcdef").contains("9876543210}");
        assertThat(b.getCustomerPhone()).as("stored record untouched").isEqualTo("9000000001");
    }

    @Test
    void vendorAfterPayment_seesContact_butNeverTheJobStartCode() {
        paid();
        EventBooking v = contact.view(b, login(vendor));
        assertThat(v.getCustomerPhone()).isEqualTo("9000000001");
        assertThat(v.getVenueAddress()).isEqualTo("12 Rose Street");
        assertThat(v.getStartJobOtp()).isNull();
        assertThat(v.getAdvanceRazorpayPaymentId()).isNull();
    }

    @Test
    void whenMaskedCallsAreLive_thePaidVendorGetsTheAddressOnly() {
        paid();
        EventBooking v = access(false).view(b, login(vendor));
        assertThat(v.getCustomerPhone()).isNull();
        assertThat(v.getVenueAddress()).isEqualTo("12 Rose Street");
        assertThat(v.getSpecialRequests()).doesNotContain("43210");
    }

    @Test
    void contactCloses48HoursAfterTheJob_andOnCancel() {
        paid();
        b.setStatus(EventBookingStatus.COMPLETED);
        b.setCompletedAt(OffsetDateTime.now().minusHours(47));
        assertThat(contact.partnerView(b).getCustomerPhone()).isNotNull();
        b.setCompletedAt(OffsetDateTime.now().minusHours(49));
        assertClosed(contact.partnerView(b));
        b.setCompletedAt(null);
        b.setStatus(EventBookingStatus.CANCELLED);
        assertClosed(contact.partnerView(b));
    }

    @Test
    void siteVisitBeforePayment_opensTheAddressOnly() {
        b.setMenuDescription("{\"type\":\"CARPENTER\",\"siteVisit\":{\"date\":\"2026-12-26\"}}");
        EventBooking v = contact.partnerView(b);
        assertThat(v.getVenueAddress()).isEqualTo("12 Rose Street");
        assertThat(v.getCustomerPhone()).isNull();
    }

    @Test
    void openRequest_alsoHidesWhoIsAsking() {
        EventBooking v = contact.openRequestView(b);
        assertClosed(v);
        assertThat(v.getCustomerName()).isNull();
        assertThat(v.getCustomerId()).isNull();
    }

    @Test
    void customerSeesTheVendorsNumberOnlyAfterPaying_andNeverPayoutOrNotes() {
        VendorAssignmentResponse a = new VendorAssignmentResponse(UUID.randomUUID(), b.getId(), vendorRow, vendor, "Asha Music",
                "9000000002", "v@example.com", null, null, null, null, "asha", "Bangalore", VendorAssignmentStatus.CONFIRMED,
                null, null, null, null, 5000L, "PENDING", "ref", null, "note", java.time.OffsetDateTime.parse("2026-12-25T20:00:00+05:30"));
        VendorAssignmentResponse before = contact.view(a, b, ContactAccess.Role.CUSTOMER);
        assertThat(before.vendorPhone()).isNull();
        assertThat(before.vendorEmail()).isNull();
        assertThat(before.payoutPaise()).isNull();
        assertThat(before.adminNotes()).isNull();
        assertThat(before.respondBy()).isEqualTo(a.respondBy());
        assertThat(before.vendorBusinessName()).isEqualTo("Asha Music");
        paid();
        assertThat(contact.view(a, b, ContactAccess.Role.CUSTOMER).vendorPhone()).isEqualTo("9000000002");
        assertThat(contact.view(a, b, ContactAccess.Role.ADMIN)).isSameAs(a);
    }

    @Test
    void cookBookings_followTheSameRule() {
        ChefBooking c = ChefBooking.builder().id(UUID.randomUUID()).customerId(customer).chefId(chefId).address("12 Rose Street")
                .pincode("560087").startJobOtp("9999").status(ChefBookingStatus.PENDING_PAYMENT).build();
        assertThatThrownBy(() -> contact.view(c, login(vendor))).isInstanceOf(NoSuchElementException.class);
        assertThat(contact.view(c, login(customer)).getAddress()).isNotNull();
        assertThat(contact.view(c, login(cook)).getAddress()).isNull();
        c.setRazorpayPaymentId("pay_2");
        c.setStatus(ChefBookingStatus.CONFIRMED);
        assertThat(contact.view(c, login(cook)).getAddress()).isEqualTo("12 Rose Street");
        assertThat(contact.view(c, login(cook)).getStartJobOtp()).isNull();
    }

    @Test
    void monthlyPlans_openOnlyForTheTwoSides() {
        ChefSubscription s = ChefSubscription.builder().customerId(customer).chefId(chefId).build();
        assertThat(contact.view(s, login(customer))).isSameAs(s);
        assertThat(contact.view(s, login(cook))).isSameAs(s);
        assertThatThrownBy(() -> contact.view(s, login(vendor))).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void publicListingText_refusesNumbers_butLeavesOldTextEditable() {
        assertThatThrownBy(() -> PublicText.check("about text", "Call 9876543210", null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("about text");
        PublicText.check("about text", "Call 9876543210", "Call 9876543210");
        PublicText.check("about text", "Weddings since 2005, from ₹75,000", null);
        assertThatThrownBy(() -> PublicText.checkListing(java.util.Map.of("aboutMd", "wa.me/919876543210"), null))
                .isInstanceOf(IllegalArgumentException.class);
        PublicText.checkListing(java.util.Map.of("homeAddress", "9876543210", "aboutMd", "Sangeet and ghazals"), null);
        assertThatThrownBy(() -> PublicText.checkJson("item details",
                java.util.Map.of("links", List.of(java.util.Map.of("url", "https://wa.me/c/919876543210"))), null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
