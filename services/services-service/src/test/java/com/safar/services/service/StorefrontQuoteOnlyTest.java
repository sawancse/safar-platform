package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.dto.StorefrontBookingRequest;
import com.safar.services.entity.*;
import com.safar.services.entity.enums.*;
import com.safar.services.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** "Request a quote" for a vendor with no listed items (Durga Pandit, 2026-12-24). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StorefrontQuoteOnlyTest {

    @Mock ServiceListingRepository listingRepo;
    @Mock ServiceItemRepository itemRepo;
    @Mock ServiceListingAvailabilityRepository availabilityRepo;
    @Mock PartnerVendorRepository partnerVendorRepo;
    @Mock EventBookingRepository eventRepo;
    @Mock EventBookingVendorRepository assignmentRepo;
    @Mock CommissionRateService commissionRateService;
    @Mock EventBookingService eventBookingService;
    @Mock VenueCalendar venueCalendar;
    @InjectMocks StorefrontBookingService service;

    final UUID customer = UUID.randomUUID();
    final UUID vendorUser = UUID.randomUUID();
    final UUID listingId = UUID.randomUUID();
    final PartnerVendor vendor = PartnerVendor.builder().id(UUID.randomUUID()).build();
    final ServiceListing listing = mock(ServiceListing.class);

    @BeforeEach
    void setUp() {
        when(listing.getId()).thenReturn(listingId);
        when(listing.getStatus()).thenReturn(ServiceListingStatus.VERIFIED);
        when(listing.getVendorUserId()).thenReturn(vendorUser);
        when(listing.getServiceType()).thenReturn("PANDIT");
        when(listing.getBusinessName()).thenReturn("Test Pandit");
        when(listing.getHomeCity()).thenReturn("Hyderabad");
        when(listing.requestFirst()).thenReturn(false);   // PAY_ADVANCE vendor
        when(listingRepo.findById(listingId)).thenReturn(Optional.of(listing));
        when(partnerVendorRepo.findByServiceListingId(listingId)).thenReturn(Optional.of(vendor));
        when(commissionRateService.effectiveRate(any())).thenReturn(new BigDecimal("15"));
        when(eventRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        when(assignmentRepo.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    StorefrontBookingRequest req(String notes) {
        return new StorefrontBookingRequest(List.of(), LocalDate.now().plusDays(20), null, "09:00",
                "Flat 4, Test Street", "Hyderabad", "500001", "Asha", "9876543210", null, notes);
    }

    @Test
    void createsAnUnpricedRequestForThatVendor() throws Exception {
        EventBooking b = service.book(customer, listingId, req("Griha pravesh puja, 20 guests"));

        assertThat(b.getStatus()).isEqualTo(EventBookingStatus.INQUIRY);
        assertThat(b.getServiceListingId()).isEqualTo(listingId);
        assertThat(b.getTotalAmountPaise()).isZero();
        assertThat(b.getAdvanceAmountPaise()).isZero();
        assertThat(b.getSpecialRequests()).contains("Griha pravesh");
        var md = new ObjectMapper().readTree(b.getMenuDescription());
        assertThat(md.path("bookingMode").asText()).isEqualTo("REQUEST_FIRST");
        assertThat(md.path("quoteOnly").asBoolean()).isTrue();
        assertThat(md.has("breakdown")).isFalse();
        assertThat(EventBookingService.storefrontItemsSummary(b.getMenuDescription())).isEqualTo("Custom quote ×1");

        ArgumentCaptor<EventBookingVendor> row = ArgumentCaptor.forClass(EventBookingVendor.class);
        verify(assignmentRepo).save(row.capture());
        assertThat(row.getValue().getVendorId()).isEqualTo(vendor.getId());
        assertThat(row.getValue().getRespondBy()).isNotNull();
        verify(eventBookingService).publish("event.booking.created", b);
    }

    @Test
    void vendorsQuoteAddsPriceAndIsNotShownAsAPriceChange() throws Exception {
        EventBooking b = service.book(customer, listingId, req("Griha pravesh puja, 20 guests"));
        String md = StorefrontBookingService.withQuote(b.getMenuDescription(), 0, 1_100_000L, "Samagri included");
        var node = new ObjectMapper().readTree(md);
        assertThat(node.path("breakdown").path("total").asLong()).isEqualTo(1_100_000L);
        assertThat(node.path("breakdown").path("advance").asLong()).isEqualTo(110_000L);
        assertThat(EventBookingService.storefrontQuoteFields(md).get("quoteChanged")).isEqualTo(false);
    }

    @Test
    void vendorCannotAcceptWithoutAPrice_andThereIsACeiling() {
        assertThatThrownBy(() -> SiteVisitRules.checkQuote("PANDIT", 0, 0, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatCode(() -> SiteVisitRules.checkQuote("PANDIT", 0, 1_100_000L, "ok")).doesNotThrowAnyException();
        assertThatThrownBy(() -> SiteVisitRules.checkQuote("PANDIT", 0, SiteVisitRules.MAX_QUOTE_PAISE + 1, "x"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void needsADescription() {
        assertThatThrownBy(() -> service.book(customer, listingId, req("puja"))).hasMessageContaining("Describe what you need");
        verify(eventRepo, never()).save(any());
    }

    @Test
    void vendorsWithListedItemsStillNeedAnItem() {
        ServiceItem item = mock(ServiceItem.class);
        when(item.getId()).thenReturn(UUID.randomUUID());
        when(item.getStatus()).thenReturn("ACTIVE");
        when(itemRepo.findByServiceListingId(listingId)).thenReturn(List.of(item));
        assertThatThrownBy(() -> service.book(customer, listingId, req("Griha pravesh puja, 20 guests")))
                .hasMessageContaining("Add at least one item");
        verify(eventRepo, never()).save(any());
    }

    @Test
    void driversKeepTheirOwnBookingPage() {
        when(listing.getServiceType()).thenReturn("DRIVER_HIRE");
        assertThatThrownBy(() -> service.book(customer, listingId, req("Drive to Pune and back")))
                .hasMessageContaining("Add at least one item");
    }
}
