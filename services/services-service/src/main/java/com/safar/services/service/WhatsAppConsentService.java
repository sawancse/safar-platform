package com.safar.services.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Who agreed to get WhatsApp messages from BhramanKaro, and who asked us to stop. */
@Slf4j
@Service
@RequiredArgsConstructor
public class WhatsAppConsentService {

    /** Wording by version. Never edit one that has been live: add a new version, here and on the web form. */
    static final Map<String, String> CONSENT_TEXTS = Map.of("v1",
            "I agree to receive WhatsApp messages from BhramanKaro about listing my business, bookings and offers "
                    + "on this number. I can stop any time by replying STOP.");

    static final Set<String> CATEGORIES = Set.of("pg", "stay", "venue", "tent", "decorate", "mehndi", "makeup",
            "cook", "photo", "driver", "rental", "other");

    private static final int MAX_PER_PHONE_PER_DAY = 5;
    private static final int MAX_OPT_INS_PER_HOUR = 300;   // the form needs no login, so cap a flood of fake sign-ups

    private final JdbcTemplate jdbc;

    public record OptIn(String phone, String name, String email, String category, String city, String pincode,
                        String consentVersion, String source) {}

    public record Consent(String phone, String action, String name, String email, String category, String city, String pincode,
                          String source, OffsetDateTime at) {}

    @Transactional
    public void optIn(OptIn req) {
        String phone = mobile(req.phone());
        String text = req.consentVersion() == null ? null : CONSENT_TEXTS.get(req.consentVersion());
        if (text == null) throw new IllegalArgumentException("Please tick the box to agree to WhatsApp messages");
        String name = clean(req.name(), 120);
        if (name == null) throw new IllegalArgumentException("Please enter your name or business name");
        String category = req.category() == null ? "" : req.category().trim().toLowerCase(Locale.ROOT);
        if (!CATEGORIES.contains(category)) throw new IllegalArgumentException("Please choose your type of business");
        String pincode = pincode(req.pincode());
        String email = email(req.email());

        Integer today = jdbc.queryForObject("select count(*) from services.whatsapp_consents "
                + "where phone = ? and action = 'OPT_IN' and created_at > now() - interval '1 day'", Integer.class, phone);
        Integer lastHour = jdbc.queryForObject("select count(*) from services.whatsapp_consents "
                + "where action = 'OPT_IN' and created_at > now() - interval '1 hour'", Integer.class);
        if (today != null && today >= MAX_PER_PHONE_PER_DAY) {
            throw new IllegalStateException("This number was submitted several times today. Please try again tomorrow.");
        }
        if (lastHour != null && lastHour >= MAX_OPT_INS_PER_HOUR) {
            log.warn("WhatsApp opt-in hourly cap reached");
            throw new IllegalStateException("We're getting a lot of sign-ups right now. Please try again in an hour.");
        }
        insert(phone, "OPT_IN", name, email, category, clean(req.city(), 80), pincode, text, source(req.source()));
    }

    /** Always accepted. Also takes the number out of the admin's manual invite queue. */
    @Transactional
    public void optOut(String rawPhone, String source) {
        String phone = mobile(rawPhone);
        List<String> last = jdbc.queryForList("select action from services.whatsapp_consents where phone = ? "
                + "order by id desc limit 1", String.class, phone);
        if (last.isEmpty() || !"OPT_OUT".equals(last.get(0))) {
            insert(phone, "OPT_OUT", null, null, null, null, null, null, source(source));
        }
        jdbc.update("update services.vendor_leads set status = 'NOT_INTERESTED', "
                + "status_note = 'Asked to stop WhatsApp messages', updated_at = now() "
                + "where phone = ? and status in ('NEW', 'INVITED')", phone);
    }

    /** Current state of every number, newest first. */
    @Transactional(readOnly = true)
    public List<Consent> current() {
        return jdbc.query("select * from (select distinct on (phone) * from services.whatsapp_consents "
                + "order by phone, id desc) c order by id desc", (rs, i) -> new Consent(
                rs.getString("phone"), rs.getString("action"), rs.getString("name"), rs.getString("email"), rs.getString("category"),
                rs.getString("city"), rs.getString("pincode"), rs.getString("source"),
                rs.getObject("created_at", OffsetDateTime.class)));
    }

    private void insert(String phone, String action, String name, String email, String category, String city,
                        String pincode, String text, String source) {
        jdbc.update("insert into services.whatsapp_consents (phone, action, name, email, category, city, pincode, consent_text, source) "
                + "values (?, ?, ?, ?, ?, ?, ?, ?, ?)", phone, action, name, email, category, city, pincode, text, source);
    }

    private static String mobile(String raw) {
        String p = LeadImportParser.normalizeMobile(raw);
        if (p == null) throw new IllegalArgumentException("Please enter a 10-digit Indian mobile number");
        return p;
    }

    /** Blank is allowed, so a form page opened before this field existed still works; the form itself asks for it. */
    static String pincode(String raw) {
        String p = raw == null ? "" : raw.replaceAll("\\s", "");
        if (p.isEmpty()) return null;
        if (!p.matches("[1-9][0-9]{5}")) throw new IllegalArgumentException("Please enter a 6-digit PIN code");
        return p;
    }

    /** Blank is allowed for the same reason as the PIN code. */
    static String email(String raw) {
        String e = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (e.isEmpty()) return null;
        if (e.length() > 160 || !e.matches("[a-z0-9._%+-]+@[a-z0-9-]+(\\.[a-z0-9-]+)*\\.[a-z]{2,}")) {
            throw new IllegalArgumentException("Please enter a valid email address");
        }
        return e;
    }

    static String clean(String s, int max) {
        if (s == null) return null;
        String t = s.replaceAll("[\\p{Cntrl}<>]", " ").replaceAll("\\s+", " ").trim();
        return t.isEmpty() ? null : t.length() > max ? t.substring(0, max) : t;
    }

    static String source(String s) {
        String t = s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "");
        return t.isEmpty() ? "web" : t.length() > 40 ? t.substring(0, 40) : t;
    }
}
