package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.VendorBankAccount;
import com.safar.services.repository.VendorBankAccountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.*;

/**
 * First-booking reward for vendors (V56): ₹100, or more for a big tent booking, once per person.
 *
 * Reads finished bookings from the database, not from Kafka: a vendor finishing a job sends no
 * "completed" event. A reward waits a few days (PENDING), becomes AVAILABLE, and is PAID together
 * with the vendor's next payout. Anything unusual is HELD for an admin instead of refused.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class VendorRewardService {

    static final String FIRST = "FIRST_BOOKING";
    static final String TOPIC = "vendor.reward.available";
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final VendorBankAccountRepository bankRepo;
    private final ResilientKafkaService kafka;

    public record Rule(boolean active, OffsetDateTime startsAt, LocalDate validFrom, LocalDate validUntil, long amountPaise, long minBookingPaise,
                       String bigServiceType, Long bigAmountPaise, Long bigMinBookingPaise,
                       int holdDays, long monthlyBudgetPaise) {}

    /** A finished booking that could earn its vendor the reward. */
    record Job(UUID vendorUserId, UUID bookingId, String bookingRef, String serviceType, long totalPaise,
               long commissionPaise, OffsetDateTime completedAt, UUID customerId, String customerPhone, String vendorPhone) {}

    public record Entry(UUID id, UUID vendorUserId, String vendor, String vendorPhone, String kind, long amountPaise,
                        String status, UUID bookingId, String bookingRef, Long bookingTotalPaise, OffsetDateTime availableAt,
                        String holdReason, String note, String payoutRef, OffsetDateTime paidAt, OffsetDateTime createdAt) {}

    public record AdminView(Rule rule, long monthSpentPaise, List<Entry> entries) {}

    public record VendorEntry(String kind, long amountPaise, String status, String bookingRef, OffsetDateTime availableAt,
                              String note, String payoutRef, OffsetDateTime paidAt) {}

    /** offerAmountPaise is null when there is no offer for this vendor (off, outside its dates, or already used). */
    public record VendorWallet(long balancePaise, Long offerAmountPaise, long minBookingPaise, Long bigAmountPaise,
                               Long bigMinBookingPaise, int holdDays, LocalDate validUntil, boolean approved, boolean accepted,
                               List<VendorEntry> entries) {}

    // ── Rules ───────────────────────────────────────────────

    public Rule rule() {
        return jdbc.queryForObject("select * from services.reward_rules where code = ?", (rs, i) -> new Rule(
                rs.getBoolean("active"), rs.getObject("starts_at", OffsetDateTime.class), rs.getObject("valid_from", LocalDate.class),
                rs.getObject("valid_until", LocalDate.class), rs.getLong("amount_paise"),
                rs.getLong("min_booking_paise"), rs.getString("big_service_type"),
                rs.getObject("big_amount_paise", Long.class), rs.getObject("big_min_booking_paise", Long.class),
                rs.getInt("hold_days"), rs.getLong("monthly_budget_paise")), FIRST);
    }

    static long amountFor(Rule r, String serviceType, long totalPaise) {
        boolean big = r.bigServiceType() != null && r.bigServiceType().equals(serviceType)
                && r.bigAmountPaise() != null && r.bigMinBookingPaise() != null && totalPaise >= r.bigMinBookingPaise();
        return big ? r.bigAmountPaise() : r.amountPaise();
    }

    /** Switches the offer on or off. Only jobs finished after it is switched on count. */
    @Transactional
    public Rule setActive(boolean active) {
        Rule before = rule();
        if (before.active() == active) return before;
        if (!active) collect();   // jobs finished while the offer was on keep their reward
        jdbc.update("update services.reward_rules set active = ?, starts_at = case when ? then now() else starts_at end, "
                + "updated_at = now() where code = ?", active, active, FIRST);
        log.info("First-booking reward switched {}", active ? "ON" : "OFF");
        return rule();
    }

    /** What an admin can change. Dates are IST days, both included; an empty one means no limit on that side. */
    public record Settings(LocalDate validFrom, LocalDate validUntil, long amountPaise, long minBookingPaise,
                           long bigAmountPaise, long bigMinBookingPaise, long monthlyBudgetPaise) {}

    /** Changes the offer for jobs not yet rewarded. Rewards already written down keep their amount. */
    @Transactional
    public Rule save(Settings s) {
        Rule before = rule();
        check(s, before, LocalDate.now(IST));
        collect();   // jobs already finished get what was promised to them
        jdbc.update("update services.reward_rules set valid_from = ?, valid_until = ?, amount_paise = ?, min_booking_paise = ?, "
                        + "big_amount_paise = ?, big_min_booking_paise = ?, monthly_budget_paise = ?, updated_at = now() where code = ?",
                s.validFrom(), s.validUntil(), s.amountPaise(), s.minBookingPaise(), s.bigAmountPaise(), s.bigMinBookingPaise(),
                s.monthlyBudgetPaise(), FIRST);
        return rule();
    }

    static void check(Settings s, Rule before, LocalDate today) {
        if (s.validFrom() != null && s.validFrom().isBefore(today) && !s.validFrom().equals(before.validFrom())) {
            throw new IllegalArgumentException("The start date can't be in the past");
        }
        if (s.validUntil() != null && s.validUntil().isBefore(today) && !s.validUntil().equals(before.validUntil())) {
            throw new IllegalArgumentException("The end date can't be in the past");
        }
        if (s.validFrom() != null && s.validUntil() != null && s.validUntil().isBefore(s.validFrom())) {
            throw new IllegalArgumentException("The end date must be on or after the start date");
        }
        if (s.amountPaise() < 100 || s.amountPaise() > MAX_REWARD || s.bigAmountPaise() < 100 || s.bigAmountPaise() > MAX_REWARD) {
            throw new IllegalArgumentException("A reward must be between ₹1 and ₹5,000");
        }
        if (s.minBookingPaise() < s.amountPaise() || s.bigMinBookingPaise() < s.bigAmountPaise()) {
            throw new IllegalArgumentException("The smallest booking can't be less than its reward");
        }
        if (s.monthlyBudgetPaise() < 0 || s.monthlyBudgetPaise() > 10_000_000L) {
            throw new IllegalArgumentException("The monthly limit must be between ₹0 and ₹1,00,000");
        }
    }

    private static final long MAX_REWARD = 500_000L;

    /** Jobs finished from this moment count: when it was switched on, or the start date if that is later. */
    static OffsetDateTime from(Rule r) {
        OffsetDateTime day = r.validFrom() == null ? null : r.validFrom().atStartOfDay(IST).toOffsetDateTime();
        return day != null && day.isAfter(r.startsAt()) ? day : r.startsAt();
    }

    /** Jobs finished before this moment count: the end of the last day. */
    static OffsetDateTime until(Rule r) {
        return r.validUntil() == null ? NEVER : r.validUntil().plusDays(1).atStartOfDay(IST).toOffsetDateTime();
    }

    private static final OffsetDateTime NEVER = OffsetDateTime.parse("9999-01-01T00:00:00Z");

    /** Can a job finished right now earn it? */
    static boolean running(Rule r, OffsetDateTime now) {
        return r.active() && r.startsAt() != null && !now.isBefore(from(r)) && now.isBefore(until(r));
    }

    // ── Hourly job ──────────────────────────────────────────

    /** Finds first bookings that earned the reward and writes them down. Returns how many. */
    public int collect() {
        Rule rule = rule();
        if (!rule.active() || rule.startsAt() == null) return 0;
        Map<UUID, Job> first = new LinkedHashMap<>();
        for (Job j : jobs(rule)) first.putIfAbsent(j.vendorUserId(), j);
        int added = 0;
        for (Job j : first.values()) {
            try {
                if (add(rule, j)) added++;
            } catch (DuplicateKeyException e) {
                log.info("Reward for vendor {} is already there", j.vendorUserId());
            }
        }
        if (added > 0) log.info("Added {} first-booking reward(s)", added);
        return added;
    }

    private List<Job> jobs(Rule rule) {
        return jdbc.query("""
                select pv.user_id, eb.id, eb.booking_ref, pv.service_type, eb.total_amount_paise,
                       coalesce(eb.platform_fee_paise, 0) fee, eb.completed_at, eb.customer_id, eb.customer_phone, pv.phone
                from chefs.event_bookings eb
                join chefs.event_booking_vendor v on v.event_booking_id = eb.id and v.status <> 'CANCELLED'
                join chefs.partner_vendors pv on pv.id = v.vendor_id
                where eb.status = 'COMPLETED' and eb.completed_at >= ? and eb.completed_at < ? and eb.total_amount_paise >= ?
                  and coalesce(eb.advance_razorpay_payment_id, '') <> ''   -- paid online
                  and eb.job_started_at is not null                        -- started with the customer's OTP
                  and exists (select 1 from services.service_listings l
                              where l.vendor_user_id = pv.user_id and l.status in ('VERIFIED', 'PAUSED'))
                  and not exists (select 1 from services.vendor_wallet_entries w
                                  where w.unique_key = 'FIRST_BOOKING:' || pv.user_id or w.event_booking_id = eb.id)
                  and not exists (%s and b0.completed_at < ?)
                order by eb.completed_at, eb.id
                """.formatted(COMPLETED_BY.formatted("pv.user_id")), (rs, i) -> new Job(
                        rs.getObject("user_id", UUID.class), rs.getObject("id", UUID.class), rs.getString("booking_ref"),
                        rs.getString("service_type"), rs.getLong("total_amount_paise"), rs.getLong("fee"),
                        rs.getObject("completed_at", OffsetDateTime.class), rs.getObject("customer_id", UUID.class),
                        rs.getString("customer_phone"), rs.getString("phone")),
                from(rule), until(rule), rule.minBookingPaise(), from(rule));
    }

    /** Subquery: bookings this person finished as a vendor (%s = their user id). */
    private static final String COMPLETED_BY = """
            select 1 from chefs.event_bookings b0
            join chefs.event_booking_vendor v0 on v0.event_booking_id = b0.id and v0.status <> 'CANCELLED'
            join chefs.partner_vendors p0 on p0.id = v0.vendor_id
            where p0.user_id = %s and b0.status = 'COMPLETED'""";

    private boolean add(Rule rule, Job j) {
        long amount = amountFor(rule, j.serviceType(), j.totalPaise());
        String hold = holdReason(rule, j, amount, sharesBankAccount(j), monthSpent());
        int n = jdbc.update("insert into services.vendor_wallet_entries (vendor_user_id, rule_code, unique_key, amount_paise, "
                        + "status, event_booking_id, available_at, hold_reason) values (?,?,?,?,?,?,?,?)",
                j.vendorUserId(), FIRST, FIRST + ":" + j.vendorUserId(), amount, hold == null ? "PENDING" : "HELD",
                j.bookingId(), j.completedAt().plusDays(rule.holdDays()), hold);
        log.info("First-booking reward of {} paise for vendor {} on {}: {}", amount, j.vendorUserId(), j.bookingRef(),
                hold == null ? "pending" : "held, " + hold);
        return n > 0;
    }

    /** Why a person should look at this reward first, or null when nothing is unusual. */
    static String holdReason(Rule rule, Job j, long amount, boolean sharedBank, long monthSpentPaise) {
        if (j.vendorUserId().equals(j.customerId())) return "The customer and the vendor are the same account";
        String customer = last10(j.customerPhone());
        if (customer != null && customer.equals(last10(j.vendorPhone()))) return "The customer and the vendor have the same phone number";
        if (sharedBank) return "The same bank account is used by the customer or by another rewarded vendor";
        if (j.commissionPaise() < amount) return "Our commission on this booking is less than the reward";
        if (monthSpentPaise + amount > rule.monthlyBudgetPaise()) return "This month's reward limit is reached";
        return null;
    }

    static String last10(String phone) {
        String d = phone == null ? "" : phone.replaceAll("\\D", "");
        return d.length() < 10 ? null : d.substring(d.length() - 10);
    }

    /** Account numbers are encrypted differently each time, so they can only be compared after decryption. */
    private boolean sharesBankAccount(Job j) {
        VendorBankAccount mine = bankRepo.findByVendorUserId(j.vendorUserId()).orElse(null);
        if (mine == null) return false;
        Set<UUID> check = new HashSet<>(jdbc.queryForList(
                "select distinct vendor_user_id from services.vendor_wallet_entries where rule_code = ?", UUID.class, FIRST));
        check.add(j.customerId());
        check.remove(j.vendorUserId());
        for (VendorBankAccount other : bankRepo.findAll()) {
            if (check.contains(other.getVendorUserId()) && mine.getIfsc().equalsIgnoreCase(other.getIfsc())
                    && mine.getAccountNumber().equals(other.getAccountNumber())) return true;
        }
        return false;
    }

    /** Rewards given this calendar month (IST), refused ones left out. */
    long monthSpent() {
        Long sum = jdbc.queryForObject("select coalesce(sum(amount_paise), 0) from services.vendor_wallet_entries "
                        + "where rule_code = ? and status <> 'REJECTED' and created_at >= ?", Long.class, FIRST,
                YearMonth.now(IST).atDay(1).atStartOfDay(IST).toOffsetDateTime());
        return sum == null ? 0 : sum;
    }

    /** Pending rewards whose waiting days are over become available, if the booking still stands. */
    public int release() {
        int released = 0;
        for (UUID id : jdbc.queryForList("select id from services.vendor_wallet_entries "
                + "where status = 'PENDING' and available_at <= now()", UUID.class)) {
            int ok = jdbc.update("update services.vendor_wallet_entries w set status = 'AVAILABLE', updated_at = now() "
                    + "where w.id = ? and w.status = 'PENDING' and " + BOOKING_STANDS, id);
            if (ok == 1) {
                released++;
                tellVendor(id);
            } else {
                jdbc.update("update services.vendor_wallet_entries set status = 'HELD', updated_at = now(), "
                        + "hold_reason = 'The booking was refunded or is no longer completed' where id = ? and status = 'PENDING'", id);
            }
        }
        if (released > 0) log.info("{} vendor reward(s) are now available", released);
        return released;
    }

    private static final String BOOKING_STANDS = "exists (select 1 from chefs.event_bookings b where b.id = w.event_booking_id "
            + "and b.status = 'COMPLETED') and not exists (select 1 from chefs.cancellation_refunds r where r.booking_id = w.event_booking_id)";

    private void tellVendor(UUID id) {
        try {
            Entry e = entry(id);
            kafka.send(TOPIC, id.toString(), JSON.writeValueAsString(Map.of(
                    "id", id.toString(), "vendorUserId", e.vendorUserId().toString(), "amountPaise", e.amountPaise(),
                    "bookingRef", Objects.toString(e.bookingRef(), ""))));
        } catch (Exception ex) {
            log.error("Reward {} is available, but the message to the vendor failed: {}", id, ex.getMessage());
        }
    }

    /** The offer as advertised to people who are not vendors yet. */
    public record PublicOffer(long amountPaise, long minBookingPaise, Long bigAmountPaise, Long bigMinBookingPaise,
                              int holdDays, LocalDate validUntil) {}

    /** Empty when nothing can be earned today, so an ended offer is never advertised. */
    public Optional<PublicOffer> publicOffer() {
        Rule r = rule();
        return running(r, OffsetDateTime.now()) ? Optional.of(new PublicOffer(r.amountPaise(), r.minBookingPaise(),
                r.bigAmountPaise(), r.bigMinBookingPaise(), r.holdDays(), r.validUntil())) : Optional.empty();
    }

    // ── Vendor ──────────────────────────────────────────────

    public VendorWallet wallet(UUID vendorUserId) {
        Rule rule = rule();
        List<VendorEntry> entries = entries("w.vendor_user_id = ?", vendorUserId).stream()
                .map(e -> new VendorEntry(e.kind(), e.amountPaise(), e.status(), e.bookingRef(), e.availableAt(),
                        e.note(), e.payoutRef(), e.paidAt())).toList();
        List<String> live = jdbc.queryForList("select service_type from services.service_listings "
                + "where vendor_user_id = ? and status in ('VERIFIED', 'PAUSED')", String.class, vendorUserId);
        boolean used = entries.stream().anyMatch(e -> FIRST.equals(e.kind()) && !"REJECTED".equals(e.status()));
        boolean offer = running(rule, OffsetDateTime.now()) && !used && !exists("select exists (" + COMPLETED_BY.formatted("?")
                + " and b0.completed_at < ?)", vendorUserId, from(rule));
        boolean big = offer && live.contains(rule.bigServiceType());
        boolean accepted = exists("""
                select exists (select 1 from chefs.event_bookings b
                    join chefs.event_booking_vendor v on v.event_booking_id = b.id and v.status in ('CONFIRMED', 'DELIVERED')
                    join chefs.partner_vendors p on p.id = v.vendor_id
                    where p.user_id = ? and b.status in ('CONFIRMED', 'ADVANCE_PAID', 'IN_PROGRESS', 'COMPLETED'))""", vendorUserId);
        return new VendorWallet(available(vendorUserId), offer ? rule.amountPaise() : null, rule.minBookingPaise(),
                big ? rule.bigAmountPaise() : null, big ? rule.bigMinBookingPaise() : null, rule.holdDays(), rule.validUntil(),
                !live.isEmpty(), accepted, entries);
    }

    private boolean exists(String sql, Object... args) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, args));
    }

    // ── Admin ───────────────────────────────────────────────

    public AdminView admin() {
        return new AdminView(rule(), monthSpent(), entries("true"));
    }

    /** What the next payout to this vendor must include. Negative if we have to take a reward back. */
    public long available(UUID vendorUserId) {
        Long sum = jdbc.queryForObject("select coalesce(sum(amount_paise), 0) from services.vendor_wallet_entries "
                + "where vendor_user_id = ? and status = 'AVAILABLE'", Long.class, vendorUserId);
        return sum == null ? 0 : sum;
    }

    /** A held reward was checked and is fine. It still waits for its waiting days. */
    public void approve(UUID id, UUID adminId) {
        int n = jdbc.update("update services.vendor_wallet_entries set status = 'PENDING', decided_by = ?, updated_at = now() "
                + "where id = ? and status = 'HELD'", adminId, id);
        if (n == 0) throw new IllegalStateException("Only a held reward can be approved");
        release();
    }

    /**
     * Refuses a reward, or takes back one that was already paid (from the next payout).
     * After a refusal, a later booking can still earn the vendor the reward.
     */
    @Transactional
    public void reject(UUID id, String reason, UUID adminId) {
        String why = WhatsAppConsentService.clean(reason, 300);
        if (why == null) throw new IllegalArgumentException("Please write a reason. The vendor sees it.");
        int n = jdbc.update("update services.vendor_wallet_entries set status = 'REJECTED', note = ?, decided_by = ?, "
                + "unique_key = unique_key || ':rejected:' || id, updated_at = now() "
                + "where id = ? and rule_code = ? and status in ('PENDING', 'HELD', 'AVAILABLE')", why, adminId, id, FIRST);
        if (n == 1) return;
        try {
            n = jdbc.update("insert into services.vendor_wallet_entries (vendor_user_id, rule_code, unique_key, amount_paise, status, "
                    + "event_booking_id, available_at, note, decided_by) select vendor_user_id, 'REVERSAL', 'REVERSAL:' || id, "
                    + "-amount_paise, 'AVAILABLE', event_booking_id, now(), ?, ? from services.vendor_wallet_entries "
                    + "where id = ? and rule_code = ? and status = 'PAID'", why, adminId, id, FIRST);
        } catch (DuplicateKeyException e) {
            throw new IllegalStateException("This reward was already taken back");
        }
        if (n == 0) throw new IllegalStateException("This reward can't be changed any more");
    }

    /**
     * Records that the wallet balance went out with a payout. The admin confirms the amount they saw;
     * if it changed in between, nothing is recorded so the transfer and our records can't differ.
     */
    @Transactional
    public void settle(UUID vendorUserId, long expectedPaise, String payoutRef) {
        List<Long> amounts = jdbc.queryForList("update services.vendor_wallet_entries set status = 'PAID', payout_ref = ?, "
                + "paid_at = now(), updated_at = now() where vendor_user_id = ? and status = 'AVAILABLE' returning amount_paise",
                Long.class, payoutRef, vendorUserId);
        long sum = amounts.stream().mapToLong(Long::longValue).sum();
        if (sum != expectedPaise) {
            throw new IllegalStateException("The vendor's reward balance has changed. Close this window, open it again and check the total.");
        }
    }

    private Entry entry(UUID id) {
        return entries("w.id = ?", id).stream().findFirst().orElseThrow(() -> new NoSuchElementException("Reward not found"));
    }

    private List<Entry> entries(String where, Object... args) {
        return jdbc.query("""
                select w.*, b.booking_ref, b.total_amount_paise, p.business_name, p.phone from services.vendor_wallet_entries w
                left join chefs.event_bookings b on b.id = w.event_booking_id
                left join lateral (select business_name, phone from chefs.partner_vendors where user_id = w.vendor_user_id
                                   order by created_at limit 1) p on true
                where %s order by (w.status = 'HELD') desc, w.created_at desc limit 500""".formatted(where), ENTRY, args);
    }

    private static final RowMapper<Entry> ENTRY = (rs, i) -> new Entry(rs.getObject("id", UUID.class),
            rs.getObject("vendor_user_id", UUID.class), rs.getString("business_name"), rs.getString("phone"),
            rs.getString("rule_code"), rs.getLong("amount_paise"), rs.getString("status"),
            rs.getObject("event_booking_id", UUID.class), rs.getString("booking_ref"),
            rs.getObject("total_amount_paise", Long.class), rs.getObject("available_at", OffsetDateTime.class),
            rs.getString("hold_reason"), rs.getString("note"), rs.getString("payout_ref"),
            rs.getObject("paid_at", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class));
}
