package com.safar.services.service;

import com.safar.services.entity.VendorInvite;
import com.safar.services.repository.VendorInviteRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Vendor invite token lifecycle (Pattern E — Zomato BD WhatsApp outreach).
 *
 * Flow:
 *  1. BD agent calls create(phone, type, ...) → token + deep-link URL returned.
 *     Agent pastes URL into WhatsApp (manual mode) or system templates it
 *     via MSG91 (V2).
 *  2. Vendor taps URL → wizard calls markOpened(token) → opened_at stamped.
 *  3. Vendor advances past step 1 → markStarted(token).
 *  4. Vendor hits Submit → markSubmitted(token, listingId) — links the invite
 *     to the listing so we can attribute approvals back to the BD agent.
 *  5. Admin approves the listing → markCompleted(token) (called by listening
 *     for service.listing.published Kafka event in V2; for now optional).
 *
 * 30-day TTL — expired invites can't be opened.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class VendorInviteService {

    private final VendorInviteRepository repo;
    private final com.safar.services.config.KycGatesConfig kycGates;
    private static final SecureRandom RNG = new SecureRandom();

    @Value("${safar.web-url:https://bhramankaro.com}")
    private String safarWebUrl;

    @Transactional
    public VendorInvite create(String phone, String serviceType, String businessName,
                               String notes, String sentVia, UUID sentBy) {
        if (phone == null || phone.isBlank()) throw new IllegalArgumentException("phone required");
        if (serviceType == null || serviceType.isBlank()) throw new IllegalArgumentException("serviceType required");

        String token = generateToken();
        OffsetDateTime now = OffsetDateTime.now();

        VendorInvite invite = VendorInvite.builder()
                .inviteToken(token)
                .phone(phone.trim())
                .serviceType(serviceType)
                .businessName(businessName)
                .notes(notes)
                .sentAt(now)
                .sentVia(sentVia == null ? "MANUAL" : sentVia)
                .sentBy(sentBy)
                .expiresAt(now.plusDays(30))
                .build();

        VendorInvite saved = repo.save(invite);
        log.info("Vendor invite created: token={}, phone={}, type={}, by={}",
                token.substring(0, 8) + "…", phone, serviceType, sentBy);
        return saved;
    }

    @Transactional(readOnly = true)
    public Optional<VendorInvite> findActiveByToken(String token) {
        return repo.findByInviteToken(token).filter(this::isActive);
    }

    @Transactional
    public Optional<VendorInvite> markOpened(String token) {
        return repo.findByInviteToken(token).map(invite -> {
            if (!isActive(invite)) return invite;     // expired or cancelled — silently no-op
            if (invite.getOpenedAt() == null) {
                invite.setOpenedAt(OffsetDateTime.now());
                return repo.save(invite);
            }
            return invite;
        });
    }

    @Transactional
    public void markStarted(String token) {
        repo.findByInviteToken(token).ifPresent(invite -> {
            if (isActive(invite) && invite.getOnboardingStartedAt() == null) {
                invite.setOnboardingStartedAt(OffsetDateTime.now());
                repo.save(invite);
            }
        });
    }

    @Transactional
    public void markSubmitted(String token, UUID serviceListingId) {
        repo.findByInviteToken(token).ifPresent(invite -> {
            if (isActive(invite)) {
                invite.setSubmittedAt(OffsetDateTime.now());
                invite.setServiceListingId(serviceListingId);
                repo.save(invite);
            }
        });
    }

    @Transactional
    public void markCompleted(UUID serviceListingId) {
        repo.findFirstByServiceListingId(serviceListingId)
                .filter(i -> i.getCompletedAt() == null)
                .ifPresent(invite -> {
                    invite.setCompletedAt(OffsetDateTime.now());
                    repo.save(invite);
                });
    }

    /**
     * The vendor created their listing from an invite link: remember which listing it is,
     * so submit and approval can be tracked against the invite. No-op for unknown, expired
     * or already-linked invites.
     */
    @Transactional
    public void linkListing(String token, UUID serviceListingId) {
        if (token == null || token.isBlank() || serviceListingId == null) return;
        repo.findByInviteToken(token.trim()).ifPresent(invite -> {
            if (!isActive(invite) || invite.getServiceListingId() != null) return;
            invite.setServiceListingId(serviceListingId);
            if (invite.getOnboardingStartedAt() == null) invite.setOnboardingStartedAt(OffsetDateTime.now());
            repo.save(invite);
            log.info("Vendor invite {}… now linked to listing {}", invite.getInviteToken().substring(0, 8), serviceListingId);
        });
    }

    @Transactional
    public void markSubmittedByListing(UUID serviceListingId) {
        repo.findFirstByServiceListingId(serviceListingId)
                .filter(i -> i.getSubmittedAt() == null)
                .ifPresent(invite -> {
                    invite.setSubmittedAt(OffsetDateTime.now());
                    repo.save(invite);
                });
    }

    /** An invite can be sent again while it's live and the vendor hasn't finished onboarding. */
    public boolean isReusable(VendorInvite invite) {
        return isActive(invite) && invite.getCompletedAt() == null;
    }

    /** The link is about to be sent: count its 30 days from now, not from when the list was made. */
    @Transactional
    public VendorInvite renew(VendorInvite invite) {
        OffsetDateTime now = OffsetDateTime.now();
        invite.setSentAt(now);
        invite.setExpiresAt(now.plusDays(30));
        return repo.save(invite);
    }

    @Transactional
    public VendorInvite cancel(UUID inviteId) {
        VendorInvite invite = repo.findById(inviteId)
                .orElseThrow(() -> new IllegalArgumentException("Invite not found: " + inviteId));
        if (invite.getOpenedAt() != null) {
            throw new IllegalStateException("Cannot cancel — vendor already opened the invite");
        }
        invite.setCancelledAt(OffsetDateTime.now());
        return repo.save(invite);
    }

    @Transactional(readOnly = true)
    public List<VendorInvite> listAll() {
        return repo.findAllByOrderBySentAtDesc();
    }

    @Transactional(readOnly = true)
    public List<VendorInvite> listByServiceType(String serviceType) {
        return repo.findByServiceTypeOrderBySentAtDesc(serviceType);
    }

    /** Build the WhatsApp-friendly deep-link URL for this invite. */
    public String buildDeepLink(VendorInvite invite) {
        String typeSlug = serviceTypeSlug(invite.getServiceType());
        return safarWebUrl + "/vendor/onboard/" + typeSlug + "?invite=" + invite.getInviteToken();
    }

    /** Pre-canned WhatsApp message body — admin can copy-paste into their personal WhatsApp. */
    public String buildWhatsAppMessage(VendorInvite invite) {
        java.util.List<String> docs = new java.util.ArrayList<>();
        try {
            kycGates.requiredFor(com.safar.services.entity.enums.ServiceListingType.valueOf(invite.getServiceType()))
                    .stream().sorted()
                    .forEach(d -> docs.add(com.safar.services.config.GlobalExceptionHandler.kycLabel(d)));
        } catch (IllegalArgumentException | NullPointerException e) {
            // unknown / legacy type: no document line
        }
        return whatsAppMessage(invite.getServiceType(), invite.getBusinessName(), buildDeepLink(invite), docs);
    }

    /**
     * Invite text for one vendor type: a pitch that fits the business, the link, and the KYC
     * documents that type actually needs (from KycGatesConfig), so a tent house isn't told about FSSAI.
     */
    static String whatsAppMessage(String serviceType, String businessName, String link, java.util.List<String> requiredDocs) {
        String name = businessName == null || businessName.isBlank() ? "there" : businessName.trim();
        String pitch = switch (serviceType == null ? "" : serviceType) {
            case "TENT_HOUSE"       -> "list your tent house on BhramanKaro and get wedding and function bookings in your city.";
            case "MEHENDI"          -> "list your mehndi work on BhramanKaro and get bridal and guest mehndi bookings.";
            case "MAKEUP_ARTIST"    -> "list your makeup work on BhramanKaro and get bridal and party makeup bookings.";
            case "CARPENTER"        -> "list your carpentry work on BhramanKaro and get furniture, wardrobe and repair jobs from homeowners near you.";
            case "INTERIOR_DESIGNER" -> "list your interiors practice on BhramanKaro and get home and office project enquiries near you.";
            case "DECORATOR"        -> "list your decoration work on BhramanKaro and get wedding and party bookings.";
            case "VENUE"            -> "list your venue on BhramanKaro and get wedding and event bookings by date.";
            case "APPLIANCE_RENTAL" -> "list your rental items on BhramanKaro and get event rental bookings.";
            case "CAKE_DESIGNER"    -> "sell your cakes on BhramanKaro and get celebration orders.";
            case "SINGER"           -> "get booked for weddings, sangeet and parties on BhramanKaro.";
            case "PANDIT"           -> "get puja bookings from families near you on BhramanKaro.";
            case "STAFF_HIRE"       -> "get event staffing bookings on BhramanKaro.";
            case "DRIVER_HIRE"      -> "get driver bookings on BhramanKaro.";
            case "COOK"             -> "get cooking and catering bookings on BhramanKaro.";
            default                 -> "start getting bookings on BhramanKaro.";
        };
        String docsLine = requiredDocs == null || requiredDocs.isEmpty() ? ""
                : " You'll need " + joinWithAnd(requiredDocs) + " to publish.";
        return "Hi " + name + " — " + pitch
                + "\n\nSet up your page in 10 minutes: " + link
                + "\n\nYour phone number is pre-filled." + docsLine
                + "\n\nNot interested? Reply STOP and we won't message you again.";
    }

    private static String joinWithAnd(java.util.List<String> items) {
        if (items.size() == 1) return items.get(0);
        return String.join(", ", items.subList(0, items.size() - 1)) + " and " + items.get(items.size() - 1);
    }

    private boolean isActive(VendorInvite invite) {
        if (invite.getCancelledAt() != null) return false;
        if (invite.getExpiresAt() != null && invite.getExpiresAt().isBefore(OffsetDateTime.now())) return false;
        return true;
    }

    private String generateToken() {
        byte[] bytes = new byte[32];
        RNG.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private String serviceTypeSlug(String serviceType) {
        return switch (serviceType) {
            case "CAKE_DESIGNER" -> "cake";
            case "SINGER" -> "singer";
            case "PANDIT" -> "pandit";
            case "DECORATOR" -> "decor";
            case "STAFF_HIRE" -> "staff-hire";
            default -> serviceType.toLowerCase().replace('_', '-');
        };
    }
}
