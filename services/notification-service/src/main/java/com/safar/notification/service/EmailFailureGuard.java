package com.safar.notification.service;

import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.AddressException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/**
 * Stops emailing an address that keeps failing. After {@code maxFailures} failures the address is
 * paused; when the pause ends one email is let through, and another failure pauses it again.
 * Only failures of the address itself count, so a mail server outage never blocks a customer.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class EmailFailureGuard {

    /** Must be longer than the pause, so that a failure after the pause blocks again at once. */
    private static final int COUNT_DAYS = 90;

    private final JdbcTemplate jdbc;

    @Value("${notification.email-failures.max:3}")
    private int maxFailures = 3;

    @Value("${notification.email-failures.pause-days:30}")
    private int pauseDays = 30;

    public boolean isBlocked(String email) {
        try {
            Instant now = Instant.now();
            Boolean blocked = jdbc.queryForObject("""
                    SELECT count(*) >= ? AND max(failed_at) > ?
                    FROM notifications.email_failures f WHERE email = ? AND failed_at > ?
                      AND NOT EXISTS (SELECT 1 FROM notifications.email_confirmations c
                                      WHERE c.email = f.email AND c.confirmed_at >= f.failed_at)""",
                    Boolean.class, maxFailures, Timestamp.from(now.minus(pauseDays, ChronoUnit.DAYS)),
                    normalize(email), Timestamp.from(now.minus(COUNT_DAYS, ChronoUnit.DAYS)));
            return Boolean.TRUE.equals(blocked);
        } catch (Exception e) {
            log.warn("Could not check email failures, sending anyway: {}", e.getMessage());
            return false;
        }
    }

    /**
     * One permanent failure since the owner last confirmed the address is enough to warn them.
     * Temporary ones (4xx, such as a full inbox that may be emptied) are not.
     */
    public boolean isNotWorking(String email) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM notifications.email_failures f
                WHERE email = ? AND failed_at > ?
                  AND (source_ref LIKE 'smtp:%' OR reason ~ '^(smtp; *)?5[0-9][0-9][ -]')
                  AND NOT EXISTS (SELECT 1 FROM notifications.email_confirmations c
                                  WHERE c.email = f.email AND c.confirmed_at >= f.failed_at))""",
                Boolean.class, normalize(email),
                Timestamp.from(Instant.now().minus(COUNT_DAYS, ChronoUnit.DAYS))));
    }

    public void confirm(String email) {
        jdbc.update("""
                INSERT INTO notifications.email_confirmations (email, confirmed_at) VALUES (?, ?)
                ON CONFLICT (email) DO UPDATE SET confirmed_at = EXCLUDED.confirmed_at""",
                normalize(email), Timestamp.from(Instant.now()));
    }

    /** Counts the failure if the address was refused; connection and login problems are ignored. */
    public void recordSendFailure(String email, Exception error) {
        if (!isAddressRejected(error)) return;
        // Hourly key: the HTML email and its plain-text fallback are one failure, not two.
        long hour = Instant.now().getEpochSecond() / 3600;
        record(email, error.getMessage(), "smtp:" + normalize(email) + ":" + hour, Instant.now());
    }

    public void record(String email, String reason, String sourceRef, Instant failedAt) {
        try {
            int added = jdbc.update("""
                    INSERT INTO notifications.email_failures (email, reason, source_ref, failed_at)
                    VALUES (?, ?, ?, ?) ON CONFLICT (source_ref) DO NOTHING""",
                    normalize(email), cut(reason), cut(sourceRef), Timestamp.from(failedAt));
            if (added > 0) log.warn("Email failure counted for {}: {}", email, cut(reason));
        } catch (Exception e) {
            log.warn("Could not save email failure for {}: {}", email, e.getMessage());
        }
    }

    static boolean isAddressRejected(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof AddressException) return true;
            if (t instanceof MailSendException m) {
                for (Exception inner : m.getMessageExceptions()) {
                    if (inner != t && isAddressRejected(inner)) return true;
                }
            }
            if (t instanceof SendFailedException s && hasPermanentRejection(s)) return true;
        }
        return false;
    }

    private static boolean hasPermanentRejection(SendFailedException failure) {
        for (Exception e = failure; e instanceof MessagingException m; e = m.getNextException()) {
            if (e instanceof SMTPAddressFailedException a) {
                return a.getReturnCode() >= 500 && !isAboutUs(a.getMessage());
            }
        }
        return false;
    }

    /** Refused because of us (5.7.x: spam, policy, SPF/DKIM, sending limits), not because of the address. */
    static boolean isAboutUs(String reason) {
        return reason != null && (reason.contains("5.7.") || reason.toLowerCase(Locale.ROOT).contains("spam"));
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static String cut(String s) {
        return s == null || s.length() <= 500 ? s : s.substring(0, 500);
    }
}
