package com.safar.services.privacy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.safar.services.dto.EventStaffAssignmentResponse;
import com.safar.services.dto.VendorAssignmentResponse;
import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.ChefProfile;
import com.safar.services.entity.ChefSubscription;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.ChefBookingStatus;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.ChefBookingRepository;
import com.safar.services.repository.ChefProfileRepository;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.PartnerVendorRepository;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * The contact rule for service and cook bookings: who may open a booking, and which contact details
 * each side gets (PRD "Private numbers", section 1).
 *
 * <ul>
 *   <li>Outsiders get "not found", so booking ids can't be probed.</li>
 *   <li>Phone, email and street address open when a payment is recorded, not when a status changes.</li>
 *   <li>They close 48 hours after the job, and at once when the booking is cancelled.</li>
 *   <li>The job-start code is only ever shown to the customer.</li>
 * </ul>
 * Every view is a copy: the stored record is never changed.
 */
@Component
public class ContactAccess {

    public enum Role { CUSTOMER, PARTNER, ADMIN }

    static final Duration OPEN_AFTER_JOB = Duration.ofHours(48);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final EventBookingRepository events;
    private final ChefBookingRepository cookBookings;
    private final ChefProfileRepository cooks;
    private final PartnerVendorRepository vendors;
    private final EventBookingVendorRepository assignments;
    private final boolean showNumberAfterPayment;

    public ContactAccess(EventBookingRepository events, ChefBookingRepository cookBookings,
                         ChefProfileRepository cooks, PartnerVendorRepository vendors,
                         EventBookingVendorRepository assignments,
                         @Value("${contact.show-number-after-payment:true}") boolean showNumberAfterPayment) {
        this.events = events;
        this.cookBookings = cookBookings;
        this.cooks = cooks;
        this.vendors = vendors;
        this.assignments = assignments;
        this.showNumberAfterPayment = showNumberAfterPayment;
    }

    // ── Who is asking ─────────────────────────────────────────

    public Role roleOn(EventBooking b, Authentication auth) {
        UUID user = userId(auth);
        if (isAdmin(auth)) return Role.ADMIN;
        if (user.equals(b.getCustomerId())) return Role.CUSTOMER;
        if (isCook(user, b.getChefId()) || isAssignedVendor(user, b.getId())) return Role.PARTNER;
        throw notFound();
    }

    public Role roleOn(ChefBooking b, Authentication auth) {
        UUID user = userId(auth);
        if (isAdmin(auth)) return Role.ADMIN;
        if (user.equals(b.getCustomerId())) return Role.CUSTOMER;
        if (isCook(user, b.getChefId())) return Role.PARTNER;
        throw notFound();
    }

    public EventBooking event(UUID id) {
        return events.findById(id).orElseThrow(ContactAccess::notFound);
    }

    public ChefBooking cookBooking(UUID id) {
        return cookBookings.findById(id).orElseThrow(ContactAccess::notFound);
    }

    private boolean isCook(UUID user, UUID chefId) {
        return chefId != null && cooks.findById(chefId).map(ChefProfile::getUserId).filter(user::equals).isPresent();
    }

    private boolean isAssignedVendor(UUID user, UUID bookingId) {
        List<UUID> mine = vendors.findAllByUserId(user).stream().map(v -> v.getId()).toList();
        return !mine.isEmpty() && assignments.findByEventBookingIdOrderByCreatedAtDesc(bookingId).stream()
                .anyMatch(a -> a.getStatus() != VendorAssignmentStatus.CANCELLED && mine.contains(a.getVendorId()));
    }

    // ── When contact is open ──────────────────────────────────

    /** Paid, not cancelled, and not more than 48 hours after the job. */
    public static boolean isOpen(EventBooking b) {
        boolean paid = b.getAdvanceRazorpayPaymentId() != null || b.getBalanceRazorpayPaymentId() != null
                || b.getAdvanceCashAt() != null || b.getBalanceCashAt() != null;
        return paid && b.getStatus() != EventBookingStatus.CANCELLED && recent(b.getCompletedAt());
    }

    public static boolean isOpen(ChefBooking b) {
        boolean paid = b.getRazorpayPaymentId() != null || b.getAdvanceCashAt() != null || b.getBalanceCashAt() != null;
        return paid && b.getStatus() != ChefBookingStatus.CANCELLED
                && recent(b.getCompletedAt());
    }

    private static boolean recent(OffsetDateTime completedAt) {
        return completedAt == null || completedAt.isAfter(OffsetDateTime.now().minus(OPEN_AFTER_JOB));
    }

    // ── Views ─────────────────────────────────────────────────

    /** The booking as this person may see it; "not found" when it isn't theirs. */
    public EventBooking view(EventBooking b, Authentication auth) {
        return roleOn(b, auth) == Role.PARTNER ? partnerView(b) : b;
    }

    public ChefBooking view(ChefBooking b, Authentication auth) {
        return roleOn(b, auth) == Role.PARTNER ? partnerView(b) : b;
    }

    /** For the vendor or cook doing the job. */
    public EventBooking partnerView(EventBooking b) {
        EventBooking v = new EventBooking();
        BeanUtils.copyProperties(b, v);
        v.setStartJobOtp(null);
        v.setAdvanceRazorpayOrderId(null);
        v.setAdvanceRazorpayPaymentId(null);
        v.setBalanceRazorpayOrderId(null);
        v.setBalanceRazorpayPaymentId(null);
        boolean open = isOpen(b);
        if (!open || !showNumberAfterPayment) {
            v.setCustomerPhone(null);
            v.setCustomerEmail(null);
            hideText(v);
        }
        if (!open && !addressNeededBeforePayment(b)) {
            v.setVenueAddress(null);
            v.setPincode(null);
        }
        return v;
    }

    /** An open request any matching vendor could claim: no name, contact or street address. */
    public EventBooking openRequestView(EventBooking b) {
        EventBooking v = partnerView(b);
        v.setCustomerId(null);
        v.setCustomerName(null);
        v.setCustomerPhone(null);
        v.setCustomerEmail(null);
        v.setVenueAddress(null);
        v.setPincode(null);
        hideText(v);
        return v;
    }

    public ChefBooking partnerView(ChefBooking b) {
        ChefBooking v = new ChefBooking();
        BeanUtils.copyProperties(b, v);
        v.setStartJobOtp(null);
        v.setRazorpayOrderId(null);
        v.setRazorpayPaymentId(null);
        v.setBalanceRazorpayOrderId(null);
        v.setBalanceRazorpayPaymentId(null);
        boolean open = isOpen(b);
        if (!open || !showNumberAfterPayment) v.setSpecialRequests(ContactText.hide(b.getSpecialRequests()));
        if (!open) {
            v.setAddress(null);
            v.setPincode(null);
        }
        return v;
    }

    /** Monthly cook plans have no online payment recorded; they open only for the two sides and admins. */
    public ChefSubscription view(ChefSubscription s, Authentication auth) {
        UUID user = userId(auth);
        if (isAdmin(auth) || user.equals(s.getCustomerId()) || isCook(user, s.getChefId())) return s;
        throw notFound();
    }

    public VendorAssignmentResponse view(VendorAssignmentResponse a, EventBooking b, Role role) {
        if (a == null || role == Role.ADMIN) return a;
        boolean contact = role == Role.PARTNER || (isOpen(b) && showNumberAfterPayment);
        boolean own = role == Role.PARTNER;
        return new VendorAssignmentResponse(a.id(), a.eventBookingId(), a.vendorId(), a.vendorUserId(),
                a.vendorBusinessName(), contact ? a.vendorPhone() : null, contact ? a.vendorEmail() : null,
                a.vendorServiceType(), a.vendorRatingAvg(), a.vendorJobsCompleted(), a.vendorRatingCount(),
                a.vendorSlug(), a.vendorCity(), a.status(), a.assignedAt(), a.confirmedAt(), a.deliveredAt(),
                a.cancelledAt(), own ? a.payoutPaise() : null, own ? a.payoutStatus() : null,
                own ? a.payoutRef() : null, own ? a.payoutAt() : null, null, a.respondBy());
    }

    public EventStaffAssignmentResponse view(EventStaffAssignmentResponse s, EventBooking b, Role role) {
        if (role != Role.CUSTOMER || (isOpen(b) && showNumberAfterPayment)) return s;
        return new EventStaffAssignmentResponse(s.id(), s.bookingId(), s.staffId(), s.role(), s.ratePaise(),
                s.assignedAt(), s.checkInAt(), s.checkInOtp(), s.rating(), s.ratedAt(), s.ratingComment(), s.noShow(),
                s.name(), null, s.photoUrl(), s.kycStatus(), s.yearsExperience(), s.languages(), s.poolMember());
    }

    // ── Helpers ───────────────────────────────────────────────

    /** A scheduled site visit needs the address; at a venue the address is the vendor's own. */
    private static boolean addressNeededBeforePayment(EventBooking b) {
        if (b.getStatus() == EventBookingStatus.CANCELLED || b.getStatus() == EventBookingStatus.COMPLETED) return false;
        JsonNode md = json(b.getMenuDescription());
        return md != null && ("VENUE".equals(md.path("type").asText()) || md.path("siteVisit").hasNonNull("date"));
    }

    private static void hideText(EventBooking v) {
        v.setSpecialRequests(ContactText.hide(v.getSpecialRequests()));
        v.setMenuDescription(hideInJson(v.getMenuDescription()));
        v.setServicesJson(hideInJson(v.getServicesJson()));
    }

    /** Only the text values are checked: ids, links to photos and amounts stay as they are. */
    static String hideInJson(String s) {
        JsonNode node = json(s);
        if (node == null) return ContactText.hide(s);
        return hide(node).toString();
    }

    private static JsonNode hide(JsonNode n) {
        if (n instanceof ObjectNode o) {
            o.properties().forEach(e -> e.setValue(hide(e.getValue())));
        } else if (n instanceof ArrayNode a) {
            for (int i = 0; i < a.size(); i++) a.set(i, hide(a.get(i)));
        } else if (n.isTextual()) {
            String t = n.asText();
            boolean id = t.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
            boolean file = t.matches("https?://\\S+\\.(?i:jpe?g|png|webp|gif|mp4|pdf)\\S*");
            return id || file ? n : TextNode.valueOf(ContactText.hide(t));
        }
        return n;
    }

    private static JsonNode json(String s) {
        if (s == null || !(s.stripLeading().startsWith("{") || s.stripLeading().startsWith("["))) return null;
        try {
            return JSON.readTree(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static UUID userId(Authentication auth) {
        if (auth == null || auth instanceof AnonymousAuthenticationToken) throw notFound();
        return UUID.fromString(auth.getName());
    }

    private static boolean isAdmin(Authentication auth) {
        return auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    private static NoSuchElementException notFound() {
        return new NoSuchElementException("Booking not found");
    }
}
