package com.safar.notification.service;

import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.search.AndTerm;
import jakarta.mail.search.ComparisonTerm;
import jakarta.mail.search.FromStringTerm;
import jakarta.mail.search.ReceivedDateTerm;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Most bad addresses are accepted by our mail server and bounce later, as a message to our own inbox.
 * This reads those delivery reports (nothing else, and without changing the mailbox) and counts them.
 */
@Component
@ConditionalOnProperty("notification.bounces.enabled")
@RequiredArgsConstructor
@Slf4j
public class BounceMailboxReader {

    private static final Pattern FIELD =
            Pattern.compile("(?im)^(Final-Recipient|Action|Diagnostic-Code):[ \\t]*(.+)$");

    private final EmailFailureGuard guard;

    @Value("${notification.bounces.host}")
    private String host;
    @Value("${notification.bounces.port:993}")
    private int port;
    @Value("${spring.mail.username}")
    private String username;
    @Value("${spring.mail.password}")
    private String password;
    /** Only reports from our own mail provider count, so a stranger can't easily block a customer. */
    @Value("${notification.bounces.trusted-domains}")
    private List<String> trustedDomains;

    record Bounce(String email, String reason) {}

    @Scheduled(initialDelay = 60_000, fixedDelay = 600_000)
    public void readBounces() {
        Properties props = new Properties();
        props.put("mail.imaps.connectiontimeout", "15000");
        props.put("mail.imaps.timeout", "30000");
        props.put("mail.imaps.ssl.checkserveridentity", "true");
        props.put("mail.imaps.peek", "true"); // leave messages unread
        try (Store store = Session.getInstance(props).getStore("imaps")) {
            store.connect(host, port, username, password);
            try (Folder inbox = store.getFolder("INBOX")) {
                inbox.open(Folder.READ_ONLY);
                Date since = Date.from(Instant.now().minus(30, ChronoUnit.DAYS));
                for (Message m : inbox.search(new AndTerm(new FromStringTerm("mailer-daemon"),
                        new ReceivedDateTerm(ComparisonTerm.GE, since)))) {
                    try {
                        count(m);
                    } catch (Exception e) {
                        log.warn("Skipped an unreadable bounce: {}", e.getMessage());
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Could not read bounces: {}", e.getMessage());
        }
    }

    void count(Message m) throws Exception {
        String[] id = m.getHeader("Message-ID");
        if (id == null || !isTrusted(m)) return;
        Bounce bounce = parse(m);
        if (bounce == null || EmailFailureGuard.isAboutUs(bounce.reason())) return;
        Date received = m.getReceivedDate() != null ? m.getReceivedDate() : m.getSentDate();
        guard.record(bounce.email(), bounce.reason(), "bounce:" + id[0].trim(),
                received != null ? received.toInstant() : Instant.now());
    }

    private boolean isTrusted(Message m) throws Exception {
        if (m.getFrom() == null || !(m.getFrom()[0] instanceof InternetAddress from)) return false;
        String domain = from.getAddress().substring(from.getAddress().indexOf('@') + 1).toLowerCase(Locale.ROOT);
        return trustedDomains.stream().anyMatch(d -> domain.equals(d) || domain.endsWith("." + d));
    }

    /** The address that finally failed, or null when this is not a report or the mail is only delayed. */
    static Bounce parse(Part part) throws Exception {
        if (part.isMimeType("message/delivery-status")) {
            String text;
            try (InputStream in = part.getInputStream()) {
                text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            String email = null, action = null, reason = null;
            Matcher f = FIELD.matcher(text);
            while (f.find()) {
                String value = f.group(2).trim();
                switch (f.group(1).toLowerCase(Locale.ROOT)) {
                    case "final-recipient" -> email = value.substring(value.indexOf(';') + 1).trim();
                    case "action" -> action = value;
                    default -> reason = value;
                }
            }
            return email != null && "failed".equalsIgnoreCase(action) ? new Bounce(email, reason) : null;
        }
        if (part.isMimeType("multipart/*") && part.getContent() instanceof Multipart parts) {
            for (int i = 0; i < parts.getCount(); i++) {
                Bounce b = parse(parts.getBodyPart(i));
                if (b != null) return b;
            }
        }
        return null;
    }
}
