package com.safar.booking.service;

import com.safar.booking.controller.MaintenanceRequestController;
import com.safar.booking.controller.PgTenancyController;
import com.safar.booking.controller.TenancySettlementController;
import com.safar.booking.entity.Booking;
import com.safar.booking.entity.MaintenanceRequest;
import com.safar.booking.entity.PgTenancy;
import com.safar.booking.entity.TenancyInvoice;
import com.safar.booking.repository.BookingRepository;
import com.safar.booking.repository.PgTenancyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TenancyAccessTest {

    private final PgTenancyRepository tenancies = mock(PgTenancyRepository.class);
    private final BookingRepository bookings = mock(BookingRepository.class);
    private final ListingServiceClient listings = mock(ListingServiceClient.class);
    private final PgTenancyService service = mock(PgTenancyService.class);
    private final TenancyAccess access = new TenancyAccess(tenancies, bookings, listings);
    private final PgTenancyController controller = new PgTenancyController(access, service, null, null);

    private final UUID id = UUID.randomUUID(), listing = UUID.randomUUID(), sourceBooking = UUID.randomUUID();
    private final UUID tenantId = UUID.randomUUID(), hostId = UUID.randomUUID();
    private final Authentication tenant = login(tenantId, "GUEST"), host = login(hostId, "HOST"),
            admin = login(UUID.randomUUID(), "ADMIN"), stranger = login(UUID.randomUUID(), "HOST");

    private static Authentication login(UUID user, String role) {
        return new UsernamePasswordAuthenticationToken(user.toString(), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role)));
    }

    @BeforeEach
    void setUp() {
        when(tenancies.findById(id)).thenReturn(Optional.of(PgTenancy.builder()
                .id(id).tenantId(tenantId).listingId(listing).sourceBookingId(sourceBooking).build()));
        when(listings.getHostId(listing)).thenReturn(hostId);
    }

    @Test
    void onlyTenantHostAndAdminSeeATenancy() {
        assertThat(access.participant(tenant, id)).isEqualTo(TenancyAccess.Party.TENANT);
        assertThat(access.participant(host, id)).isEqualTo(TenancyAccess.Party.HOST);
        assertThat(access.participant(admin, id)).isEqualTo(TenancyAccess.Party.ADMIN);
        assertThatThrownBy(() -> access.participant(stranger, id)).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void hostStepsAndTenantStepsStaySeparate() {
        assertThat(access.host(host, id)).isEqualTo(hostId);
        assertThat(access.host(admin, id)).isEqualTo(hostId);
        assertThatThrownBy(() -> access.host(tenant, id)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> access.host(stranger, id)).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> access.tenant(host, id)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> access.tenant(stranger, id)).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> access.hostInPerson(admin, id)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unknownHost_letsNobodyInAndFallsBackToTheBooking() {
        when(listings.getHostId(listing)).thenReturn(null);
        assertThatThrownBy(() -> access.participant(host, id)).isInstanceOf(NoSuchElementException.class);
        when(bookings.findById(sourceBooking)).thenReturn(Optional.of(Booking.builder().hostId(hostId).build()));
        assertThat(access.participant(host, id)).isEqualTo(TenancyAccess.Party.HOST);
        assertThatThrownBy(() -> access.participant(stranger, id)).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void listing_strangersGetOnlyTheirOwnStays() {
        controller.getTenancies(tenant, null, null, UUID.randomUUID(), Pageable.unpaged());
        verify(service).getTenancies(null, null, tenantId, Pageable.unpaged());
        assertThatThrownBy(() -> controller.getTenancies(stranger, listing, null, null, Pageable.unpaged()))
                .isInstanceOf(NoSuchElementException.class);
        controller.getTenancies(host, listing, null, null, Pageable.unpaged());
        verify(service).getTenancies(listing, null, null, Pageable.unpaged());
    }

    @Test
    void invoices_tenantCannotMarkPaid_andOverdueIsFilteredByHost() {
        TenancyInvoice invoice = mock(TenancyInvoice.class);
        UUID invoiceId = UUID.randomUUID();
        when(invoice.getTenancyId()).thenReturn(id);
        when(service.getInvoice(invoiceId)).thenReturn(invoice);
        assertThatThrownBy(() -> controller.markPaid(tenant, invoiceId, "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.markPaid(stranger, invoiceId, "x")).isInstanceOf(NoSuchElementException.class);
        verify(service, never()).markInvoicePaid(any(), any());

        when(service.getOverdueInvoices()).thenReturn(List.of(invoice));
        PgTenancy tenancy = tenancies.findById(id).orElseThrow();
        when(service.getTenancy(id)).thenReturn(tenancy);
        assertThat(controller.getOverdueInvoices(host).getBody()).hasSize(1);
        assertThat(controller.getOverdueInvoices(admin).getBody()).hasSize(1);
        assertThat(controller.getOverdueInvoices(stranger).getBody()).isEmpty();
    }

    @Test
    void settlement_eachSideApprovesOnlyForItself() {
        var settlements = mock(TenancySettlementService.class);
        var c = new TenancySettlementController(access, settlements);
        c.approveSettlement(tenant, id, "HOST");
        verify(settlements).approveSettlement(id, "TENANT");
        c.approveSettlement(host, id, "TENANT");
        verify(settlements).approveSettlement(id, "HOST");
    }

    @Test
    void ticket_mustBelongToTheTenancy() {
        var tickets = mock(MaintenanceRequestService.class);
        var c = new MaintenanceRequestController(access, tickets);
        UUID ticketId = UUID.randomUUID();
        MaintenanceRequest other = new MaintenanceRequest();
        other.setTenancyId(UUID.randomUUID());
        when(tickets.getRequest(ticketId)).thenReturn(other);
        assertThatThrownBy(() -> c.closeTicket(tenant, id, ticketId)).isInstanceOf(NoSuchElementException.class);
        verify(tickets, never()).closeTicket(any());
    }
}
