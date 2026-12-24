package com.safar.services.service;

import com.safar.services.entity.VendorInvite;
import com.safar.services.entity.VendorLead;
import com.safar.services.entity.enums.ServiceListingType;
import com.safar.services.repository.VendorInviteRepository;
import com.safar.services.repository.VendorLeadRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Vendor lead queue: bulk import (pasted text / CSV from JustDial look-ups, visits, referrals),
 * Google Places search, and one-click WhatsApp invites sent from the admin's own phone.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VendorLeadService {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final VendorLeadRepository leadRepo;
    private final VendorInviteRepository inviteRepo;
    private final VendorInviteService inviteService;
    private final GooglePlacesClient places;
    private final VendorCallListService callList;

    // ── Import ─────────────────────────────────────────────────────────────

    public record Skipped(int line, String phone, String name, String reason) {}

    public record ImportResult(int added, List<Skipped> skipped, List<LeadImportParser.Rejected> rejected) {}

    @Transactional
    public ImportResult importLeads(String text, String source, String defaultType, String defaultCity, UUID adminId) {
        String src = source == null || source.isBlank() ? "OTHER" : source.trim().toUpperCase(Locale.ROOT);
        if (!VendorLead.SOURCES.contains(src)) throw new IllegalArgumentException("Unknown source: " + source);
        String fallbackType = defaultType == null || defaultType.isBlank() ? null : serviceTypeOrNull(defaultType);
        if (defaultType != null && !defaultType.isBlank() && fallbackType == null) {
            throw new IllegalArgumentException("Unknown service type: " + defaultType);
        }

        LeadImportParser.Result parsed = LeadImportParser.parse(text);
        List<LeadImportParser.Row> rows = parsed.rows();
        Set<String> phones = rows.stream().map(LeadImportParser.Row::phone).collect(Collectors.toSet());
        Map<String, List<VendorLead>> existing = phones.isEmpty() ? Map.of()
                : leadRepo.findByPhoneIn(phones).stream().collect(Collectors.groupingBy(VendorLead::getPhone));
        Set<String> vendorPhones = vendorPhones(phones);

        List<Skipped> skipped = new ArrayList<>();
        List<LeadImportParser.Rejected> rejected = new ArrayList<>(parsed.rejected());
        Set<String> seen = new HashSet<>();
        List<VendorLead> toSave = new ArrayList<>();
        for (LeadImportParser.Row r : rows) {
            String type = r.serviceType() == null ? fallbackType : serviceTypeOrNull(r.serviceType());
            if (type == null) {
                rejected.add(new LeadImportParser.Rejected(r.line(), r.phone(), r.serviceType() == null
                        ? "no service type: pick a default type" : "unknown service type '" + r.serviceType() + "'"));
                continue;
            }
            String skip = skipReason(r.phone(), type, existing, vendorPhones);
            if (skip == null && !seen.add(r.phone() + "|" + type)) skip = "repeated in this import";
            if (skip != null) { skipped.add(new Skipped(r.line(), r.phone(), r.businessName(), skip)); continue; }

            toSave.add(VendorLead.builder()
                    .phone(r.phone()).businessName(r.businessName()).serviceType(type)
                    .city(r.city() != null ? r.city() : blankToNull(defaultCity))
                    .locality(r.locality()).notes(r.notes()).source(src).createdBy(adminId)
                    .build());
        }
        leadRepo.saveAll(toSave);
        log.info("Vendor leads imported: added={} skipped={} rejected={} source={} by={}",
                toSave.size(), skipped.size(), rejected.size(), src, adminId);
        return new ImportResult(toSave.size(), skipped, rejected);
    }

    private String skipReason(String phone, String type, Map<String, List<VendorLead>> existing, Set<String> vendorPhones) {
        if (vendorPhones.contains(last10(phone))) return "already a BhramanKaro vendor";
        for (VendorLead l : existing.getOrDefault(phone, List.of())) {
            if ("NOT_INTERESTED".equals(l.getStatus())) return "said not interested earlier";
            if (l.getServiceType().equals(type)) return "already in the lead list (" + l.getStatus().toLowerCase(Locale.ROOT) + ")";
        }
        return null;
    }

    // ── Queue ──────────────────────────────────────────────────────────────

    /** Lead plus where its invite has got to: NEW / INVITED / OPENED / STARTED / SUBMITTED / ONBOARDED, or NOT_INTERESTED / INVALID. */
    public record LeadView(VendorLead lead, String stage, OffsetDateTime openedAt, OffsetDateTime submittedAt,
                           OffsetDateTime completedAt, UUID serviceListingId) {}

    @Transactional(readOnly = true)
    public List<LeadView> list() {
        List<VendorLead> leads = leadRepo.findTop1000ByOrderByCreatedAtDesc();
        Map<UUID, VendorInvite> invites = inviteRepo.findAllById(leads.stream().map(VendorLead::getInviteId)
                        .filter(Objects::nonNull).toList()).stream()
                .collect(Collectors.toMap(VendorInvite::getId, Function.identity()));
        return leads.stream().map(l -> view(l, invites.get(l.getInviteId()))).toList();
    }

    static LeadView view(VendorLead l, VendorInvite inv) {
        String stage = l.getStatus();
        if (("INVITED".equals(stage) || "NEW".equals(stage)) && inv != null) {
            if (inv.getCompletedAt() != null) stage = "ONBOARDED";
            else if (inv.getSubmittedAt() != null) stage = "SUBMITTED";
            else if (inv.getOnboardingStartedAt() != null) stage = "STARTED";
            else if (inv.getOpenedAt() != null) stage = "OPENED";
        }
        return new LeadView(l, stage,
                inv == null ? null : inv.getOpenedAt(),
                inv == null ? null : inv.getSubmittedAt(),
                inv == null ? null : inv.getCompletedAt(),
                inv == null ? null : inv.getServiceListingId());
    }

    public long invitedToday() {
        return leadRepo.countByInvitedAtAfter(OffsetDateTime.now(IST).toLocalDate().atStartOfDay(IST).toOffsetDateTime());
    }

    public record InviteResult(LeadView lead, String deepLink, String whatsAppMessage, String whatsAppUrl) {}

    /** Invite queue: gets the WhatsApp link and counts it as messaged straight away. */
    @Transactional
    public InviteResult invite(UUID leadId, UUID adminId) {
        InviteResult r = prepareInvite(leadId, adminId);
        VendorLead lead = r.lead().lead();
        lead.setInvitedAt(OffsetDateTime.now());
        lead.setInviteCount(lead.getInviteCount() + 1);
        callList.record(leadId, "MESSAGED", null, null, adminId);
        return new InviteResult(view(lead, inviteRepo.findById(lead.getInviteId()).orElse(null)),
                r.deepLink(), r.whatsAppMessage(), r.whatsAppUrl());
    }

    /**
     * Creates (or renews) the lead's invite and returns the WhatsApp click-to-chat link for the admin to send.
     * Doesn't count as contacted: the call list asks whether it was really sent.
     */
    @Transactional
    public InviteResult prepareInvite(UUID leadId, UUID adminId) {
        VendorLead lead = leadRepo.findById(leadId).orElseThrow(() -> new NoSuchElementException("Lead not found"));
        if ("NOT_INTERESTED".equals(lead.getStatus())) throw new IllegalStateException("This vendor said they're not interested; don't message them again");
        if ("INVALID".equals(lead.getStatus())) throw new IllegalStateException("This lead is marked invalid");
        if (vendorPhones(Set.of(lead.getPhone())).contains(last10(lead.getPhone()))) {
            throw new IllegalStateException("This number already belongs to a BhramanKaro vendor");
        }

        VendorInvite inv = lead.getInviteId() == null ? null : inviteRepo.findById(lead.getInviteId()).orElse(null);
        if (inv == null || !inviteService.isReusable(inv)) {
            inv = inviteService.create(lead.getPhone(), lead.getServiceType(), lead.getBusinessName(),
                    "lead " + lead.getId() + " (" + lead.getSource() + ")", "MANUAL", adminId);
        } else {
            inv = inviteService.renew(inv);
        }
        lead.setInviteId(inv.getId());
        leadRepo.save(lead);

        String msg = inviteService.buildWhatsAppMessage(inv);
        return new InviteResult(view(lead, inv), inviteService.buildDeepLink(inv), msg, whatsAppUrl(lead.getPhone(), msg));
    }

    @Transactional
    public LeadView setStatus(UUID leadId, String status, String note) {
        VendorLead lead = leadRepo.findById(leadId).orElseThrow(() -> new NoSuchElementException("Lead not found"));
        String s = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
        if (!VendorLead.STATUSES.contains(s) || "INVITED".equals(s)) {
            throw new IllegalArgumentException("Status must be NEW, NOT_INTERESTED or INVALID");
        }
        lead.setStatus(s);
        // Reopened: back on today's call list. Closed: nothing more is planned.
        lead.setFollowUpOn("NEW".equals(s) && lead.getFirstContactedAt() != null ? java.time.LocalDate.now(IST) : null);
        lead.setUnansweredCount(0);
        lead.setStatusNote(note == null ? null : note.length() > 300 ? note.substring(0, 300) : note);
        leadRepo.save(lead);
        VendorInvite inv = lead.getInviteId() == null ? null : inviteRepo.findById(lead.getInviteId()).orElse(null);
        return view(lead, inv);
    }

    // ── Google Places ──────────────────────────────────────────────────────

    /** A search result, marked when we already know the number. */
    public record PlaceResult(GooglePlacesClient.Place place, String known) {}

    public record PlaceSearch(List<PlaceResult> results, String nextPageToken) {}

    @Transactional(readOnly = true)
    public PlaceSearch searchPlaces(String query, String pageToken) {
        GooglePlacesClient.Page page = places.search(query, pageToken);
        Set<String> phones = page.places().stream().map(GooglePlacesClient.Place::phone)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<String, List<VendorLead>> leads = phones.isEmpty() ? Map.of()
                : leadRepo.findByPhoneIn(phones).stream().collect(Collectors.groupingBy(VendorLead::getPhone));
        Set<String> vendors = vendorPhones(phones);
        List<PlaceResult> out = page.places().stream().map(p -> {
            String known = null;
            if (p.phone() == null) known = p.rawPhone() == null ? "NO_PHONE" : "LANDLINE";
            else if (vendors.contains(last10(p.phone()))) known = "VENDOR";
            else if (leads.containsKey(p.phone())) {
                known = leads.get(p.phone()).stream().map(VendorLead::getStatus)
                        .filter("NOT_INTERESTED"::equals).findFirst()
                        .orElse(leads.get(p.phone()).stream().anyMatch(l -> "INVITED".equals(l.getStatus())) ? "INVITED" : "LEAD");
            }
            return new PlaceResult(p, known);
        }).toList();
        return new PlaceSearch(out, page.nextPageToken());
    }

    /** Adds a Google result to the queue (or finds its existing lead) and invites it. */
    @Transactional
    public InviteResult inviteFromPlace(String phone, String businessName, String serviceType, String city, UUID adminId) {
        String p = LeadImportParser.normalizeMobile(phone);
        if (p == null) throw new IllegalArgumentException("Only mobile numbers can get a WhatsApp invite");
        String type = serviceTypeOrNull(serviceType);
        if (type == null) throw new IllegalArgumentException("Pick the vendor's service type");
        VendorLead lead = leadRepo.findByPhoneIn(List.of(p)).stream()
                .filter(l -> l.getServiceType().equals(type) || "NOT_INTERESTED".equals(l.getStatus()))
                .findFirst()
                .orElseGet(() -> leadRepo.save(VendorLead.builder()
                        .phone(p).businessName(cut(businessName, 200)).serviceType(type)
                        .city(cut(blankToNull(city), 80)).source("GOOGLE_MAPS").createdBy(adminId).build()));
        return invite(lead.getId(), adminId);
    }

    // ── helpers ────────────────────────────────────────────────────────────

    private Set<String> vendorPhones(Set<String> phones) {
        if (phones.isEmpty()) return Set.of();
        return new HashSet<>(leadRepo.findVendorPhonesAmong(phones.stream().map(VendorLeadService::last10).toList()));
    }

    static String whatsAppUrl(String phone, String message) {
        return "https://wa.me/" + phone.replaceAll("\\D", "") + "?text=" + URLEncoder.encode(message, StandardCharsets.UTF_8).replace("+", "%20");
    }

    static String serviceTypeOrNull(String raw) {
        if (raw == null) return null;
        String t = raw.trim().toUpperCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
        try { return ServiceListingType.valueOf(t).name(); } catch (IllegalArgumentException e) { return null; }
    }

    private static String last10(String phone) {
        String d = phone.replaceAll("\\D", "");
        return d.length() > 10 ? d.substring(d.length() - 10) : d;
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }
    private static String cut(String s, int max) { return s == null ? null : s.length() > max ? s.substring(0, max) : s; }
}
