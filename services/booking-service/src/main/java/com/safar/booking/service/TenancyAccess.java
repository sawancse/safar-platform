package com.safar.booking.service;

import com.safar.booking.entity.PgTenancy;
import com.safar.booking.repository.BookingRepository;
import com.safar.booking.repository.PgTenancyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * Who may see or change a PG tenancy: its tenant, the listing's host, or an admin. Anyone else
 * gets the same "not found" as for a tenancy that doesn't exist.
 */
@Component
@RequiredArgsConstructor
public class TenancyAccess {

    public enum Party { TENANT, HOST, ADMIN }

    private final PgTenancyRepository tenancyRepository;
    private final BookingRepository bookingRepository;
    private final ListingServiceClient listingClient;

    /** Tenant, host or admin. */
    public Party participant(Authentication auth, UUID tenancyId) {
        PgTenancy tenancy = find(tenancyId);
        if (isAdmin(auth)) return Party.ADMIN;
        UUID userId = UUID.fromString(auth.getName());
        if (userId.equals(tenancy.getTenantId())) return Party.TENANT;
        if (userId.equals(hostOf(tenancy))) return Party.HOST;
        throw notFound(tenancyId);
    }

    /** The host, or an admin on the host's behalf. Returns the host's id. */
    public UUID host(Authentication auth, UUID tenancyId) {
        UUID hostId = hostOf(find(tenancyId));
        if (isAdmin(auth) || UUID.fromString(auth.getName()).equals(hostId)) return hostId;
        if (participant(auth, tenancyId) == Party.TENANT) {
            throw new IllegalArgumentException("Only the host can do this");
        }
        throw notFound(tenancyId);
    }

    /** The host in person: nobody else, not even an admin, may sign as the host. */
    public void hostInPerson(Authentication auth, UUID tenancyId) {
        if (!UUID.fromString(auth.getName()).equals(host(auth, tenancyId))) {
            throw new IllegalArgumentException("Only the host can sign this agreement");
        }
    }

    /** The tenant, or an admin on the tenant's behalf. */
    public void tenant(Authentication auth, UUID tenancyId) {
        if (participant(auth, tenancyId) == Party.HOST) {
            throw new IllegalArgumentException("Only the tenant can do this");
        }
    }

    public void listingHost(Authentication auth, UUID listingId) {
        if (!ownsListing(auth, listingId)) throw new NoSuchElementException("Listing not found: " + listingId);
    }

    public boolean ownsListing(Authentication auth, UUID listingId) {
        return isAdmin(auth) || UUID.fromString(auth.getName()).equals(listingClient.getHostId(listingId));
    }

    public static boolean isAdmin(Authentication auth) {
        return auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    /** The listing's host; if listing-service can't answer, the host of the booking it came from. */
    public UUID hostOf(PgTenancy tenancy) {
        UUID hostId = listingClient.getHostId(tenancy.getListingId());
        if (hostId == null && tenancy.getSourceBookingId() != null) {
            hostId = bookingRepository.findById(tenancy.getSourceBookingId()).map(b -> b.getHostId()).orElse(null);
        }
        return hostId;
    }

    private PgTenancy find(UUID tenancyId) {
        return tenancyRepository.findById(tenancyId).orElseThrow(() -> notFound(tenancyId));
    }

    private static NoSuchElementException notFound(UUID tenancyId) {
        return new NoSuchElementException("Tenancy not found: " + tenancyId);
    }
}
