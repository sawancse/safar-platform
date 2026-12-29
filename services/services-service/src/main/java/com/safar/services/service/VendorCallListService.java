package com.safar.services.service;

import com.safar.services.entity.VendorInvite;
import com.safar.services.entity.VendorLead;
import com.safar.services.entity.VendorLeadContact;
import com.safar.services.entity.VendorLeadContact.Outcome;
import com.safar.services.repository.VendorInviteRepository;
import com.safar.services.repository.VendorLeadContactRepository;
import com.safar.services.repository.VendorLeadRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The daily call list: follow-ups that are due, then up to {@link #DAILY_NEW} vendors nobody has
 * contacted yet, most promising first. Nothing is sent from here; a person calls or messages and
 * records the result, which decides if and when the vendor comes back.
 */
@Service
@RequiredArgsConstructor
public class VendorCallListService {

    /** New vendors a day. Messaging many strangers from one number gets it reported and blocked. */
    static final int DAILY_NEW = 40;
    /** After this many tries in a row without an answer, leave them alone. */
    static final int MAX_UNANSWERED = 3;
    static final int MAX_FOLLOW_UP_DAYS = 180;

    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Pattern RATING = Pattern.compile("Google rating (\\d(?:\\.\\d)?) \\((\\d+)\\)");
    private static final Set<String> FINISHED = Set.of("SUBMITTED", "ONBOARDED", "NOT_INTERESTED", "INVALID");

    private final VendorLeadRepository leadRepo;
    private final VendorInviteRepository inviteRepo;
    private final VendorLeadContactRepository contactRepo;

    /** why: FOLLOW_UP (due today or earlier), OPENED (opened our link, never contacted), NEW. */
    public record Item(VendorLead lead, String stage, String why, OffsetDateTime openedAt) {}

    /** How each vendor type responds. interested = last answer was yes; joined = submitted or approved. */
    public record TypeStats(String serviceType, int leads, int contacted, int interested, int notInterested,
                            int unanswered, int joined) {}

    public record CallList(List<Item> followUps, List<Item> fresh, int newToday, int dailyNew, int newLeft,
                           Map<Outcome, Long> today, List<TypeStats> stats, List<String> cities) {}

    @Transactional(readOnly = true)
    public CallList today(String serviceType, String city) {
        List<VendorLead> leads = leadRepo.findAll();
        Map<UUID, VendorInvite> invites = inviteRepo.findAllById(leads.stream().map(VendorLead::getInviteId)
                        .filter(Objects::nonNull).toList()).stream()
                .collect(Collectors.toMap(VendorInvite::getId, Function.identity()));
        Set<String> phones = leads.stream().map(l -> last10(l.getPhone())).collect(Collectors.toSet());
        Set<String> vendors = phones.isEmpty() ? Set.of() : new HashSet<>(leadRepo.findVendorPhonesAmong(phones));
        LocalDate day = LocalDate.now(IST);
        Map<Outcome, Long> done = contactRepo.findByCreatedAtGreaterThanEqual(day.atStartOfDay(IST).toOffsetDateTime())
                .stream().collect(Collectors.groupingBy(VendorLeadContact::getOutcome, () -> new EnumMap<>(Outcome.class),
                        Collectors.counting()));
        return build(leads, invites, vendors, serviceType, city, day, done);
    }

    static CallList build(List<VendorLead> leads, Map<UUID, VendorInvite> invites, Set<String> vendors,
                          String serviceType, String city, LocalDate day, Map<Outcome, Long> done) {
        // One phone can be on the list for two services: a contact or a "no" counts for the person, not the row.
        Set<String> contacted = new HashSet<>();
        Set<String> saidNo = new HashSet<>();
        Set<String> newToday = new HashSet<>();
        for (VendorLead l : leads) {
            if (l.getFirstContactedAt() != null) contacted.add(l.getPhone());
            if ("NOT_INTERESTED".equals(l.getStatus()) || "INVALID".equals(l.getStatus())) saidNo.add(l.getPhone());
            if (l.getFirstContactedAt() != null
                    && l.getFirstContactedAt().atZoneSameInstant(IST).toLocalDate().equals(day)) newToday.add(l.getPhone());
        }

        List<Item> followUps = new ArrayList<>();
        List<Item> fresh = new ArrayList<>();
        Map<String, int[]> stats = new TreeMap<>();
        for (VendorLead l : leads) {
            VendorLeadService.LeadView v = VendorLeadService.view(l, l.getInviteId() == null ? null : invites.get(l.getInviteId()));
            count(stats.computeIfAbsent(l.getServiceType(), k -> new int[6]), l, v.stage());
            if (FINISHED.contains(v.stage()) || saidNo.contains(l.getPhone()) || vendors.contains(last10(l.getPhone()))) continue;
            if (serviceType != null && !serviceType.isBlank() && !serviceType.equalsIgnoreCase(l.getServiceType())) continue;
            if (city != null && !city.isBlank() && (l.getCity() == null || !city.trim().equalsIgnoreCase(l.getCity().trim()))) continue;
            if (l.getFollowUpOn() != null) {
                if (!l.getFollowUpOn().isAfter(day)) followUps.add(new Item(l, v.stage(), "FOLLOW_UP", v.openedAt()));
            } else if (!contacted.contains(l.getPhone())) {
                fresh.add(new Item(l, v.stage(), v.openedAt() != null ? "OPENED" : "NEW", v.openedAt()));
            }
        }
        followUps.sort(Comparator.comparing((Item i) -> !"INTERESTED".equals(i.lead().getLastOutcome()))
                .thenComparing(i -> i.lead().getFollowUpOn()));
        fresh.sort(Comparator.comparing((Item i) -> i.openedAt() == null)
                .thenComparing(i -> -score(i.lead().getNotes()))
                .thenComparing(i -> i.lead().getCreatedAt(), Comparator.nullsLast(Comparator.naturalOrder())));

        int left = Math.max(0, DAILY_NEW - newToday.size());
        return new CallList(onePerPhone(followUps, Integer.MAX_VALUE), onePerPhone(fresh, left), newToday.size(), DAILY_NEW, left,
                done, stats.entrySet().stream().map(e -> {
                    int[] n = e.getValue();
                    return new TypeStats(e.getKey(), n[0], n[1], n[2], n[3], n[4], n[5]);
                }).toList(), cities(leads));
    }

    /** Every city on the list, for the filter. The filter ignores capitals, so "mumbai" and "Mumbai" are one. */
    static List<String> cities(List<VendorLead> leads) {
        Set<String> all = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        leads.stream().map(VendorLead::getCity).filter(c -> c != null && !c.isBlank()).map(String::trim).forEach(all::add);
        return List.copyOf(all);
    }

    private static void count(int[] n, VendorLead l, String stage) {
        n[0]++;
        if (l.getFirstContactedAt() != null) n[1]++;
        if ("SUBMITTED".equals(stage) || "ONBOARDED".equals(stage)) { n[5]++; return; }
        if ("NOT_INTERESTED".equals(l.getStatus())) n[3]++;
        else if ("INTERESTED".equals(l.getLastOutcome())) n[2]++;
        else if (l.getUnansweredCount() > 0) n[4]++;
    }

    private static List<Item> onePerPhone(List<Item> items, int limit) {
        Set<String> seen = new HashSet<>();
        return items.stream().filter(i -> seen.add(i.lead().getPhone())).limit(limit).toList();
    }

    /** Rating noted on the lead, pulled towards 3.8 when few people rated: 5.0 from 2 people doesn't beat 4.7 from 500. */
    static double score(String notes) {
        Matcher m = notes == null ? null : RATING.matcher(notes);
        if (m == null || !m.find()) return 0;
        double rating = Double.parseDouble(m.group(1));
        double count = Double.parseDouble(m.group(2));
        return (rating * count + 3.8 * 20) / (count + 20);
    }

    // ── Results ────────────────────────────────────────────────────────────

    @Transactional
    public VendorLead record(UUID leadId, String outcome, String note, LocalDate followUpOn, UUID adminId) {
        Outcome o;
        try {
            o = Outcome.valueOf(outcome == null ? "" : outcome.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown result: " + outcome);
        }
        VendorLead lead = leadRepo.findById(leadId).orElseThrow(() -> new NoSuchElementException("Lead not found"));
        String cut = note == null || note.isBlank() ? null : note.trim().substring(0, Math.min(300, note.trim().length()));
        apply(lead, o, cut, followUpOn, OffsetDateTime.now(), LocalDate.now(IST));
        contactRepo.save(VendorLeadContact.builder().leadId(leadId).outcome(o).note(cut).createdBy(adminId).build());
        return leadRepo.save(lead);
    }

    static void apply(VendorLead lead, Outcome o, String note, LocalDate chosen, OffsetDateTime now, LocalDate day) {
        if ("NOT_INTERESTED".equals(lead.getStatus())) {
            throw new IllegalStateException("This vendor said they're not interested; reopen the lead first if they changed their mind");
        }
        if (chosen != null && (chosen.isBefore(day) || chosen.isAfter(day.plusDays(MAX_FOLLOW_UP_DAYS)))) {
            throw new IllegalArgumentException("Choose a follow-up date from today up to " + MAX_FOLLOW_UP_DAYS + " days ahead");
        }
        boolean unanswered = o == Outcome.MESSAGED || o == Outcome.NO_ANSWER;
        lead.setUnansweredCount(unanswered ? lead.getUnansweredCount() + 1 : 0);
        lead.setFollowUpOn(switch (o) {
            case MESSAGED -> lead.getUnansweredCount() >= MAX_UNANSWERED ? null : day.plusDays(3);
            case NO_ANSWER -> lead.getUnansweredCount() >= MAX_UNANSWERED ? null : day.plusDays(1);
            case INTERESTED -> chosen != null ? chosen : day.plusDays(2);
            case CALL_BACK -> chosen != null ? chosen : day.plusDays(1);
            case NOT_INTERESTED, WRONG_NUMBER -> null;
        });
        if (lead.getFirstContactedAt() == null) lead.setFirstContactedAt(now);
        lead.setLastContactedAt(now);
        lead.setLastOutcome(o.name());
        if (note != null) lead.setStatusNote(note);
        switch (o) {
            case NOT_INTERESTED -> lead.setStatus("NOT_INTERESTED");
            case WRONG_NUMBER -> lead.setStatus("INVALID");
            case MESSAGED -> lead.setStatus("INVITED");
            default -> { }
        }
    }

    private static String last10(String phone) {
        String d = phone.replaceAll("\\D", "");
        return d.length() > 10 ? d.substring(d.length() - 10) : d;
    }
}
