package com.safar.notification.service;

import com.safar.notification.dto.EmailContext;
import com.safar.notification.entity.ScheduledEmail;
import com.safar.notification.repository.ScheduledEmailRepository;
import jakarta.mail.Session;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EmailFailureLimitTest {

    private static MailSendException rejected(int code, String text) throws Exception {
        var address = new SMTPAddressFailedException(new InternetAddress("a@example.com"), "RCPT TO", code, text);
        var failed = new SMTPSendFailedException("RCPT TO", code, text, address, null, null,
                new InternetAddress[]{new InternetAddress("a@example.com")});
        return new MailSendException(Map.of("message", failed));
    }

    @Test
    void onlyAddressProblemsCount() throws Exception {
        assertThat(EmailFailureGuard.isAddressRejected(rejected(550, "550 5.1.1 No such user"))).isTrue();
        assertThat(EmailFailureGuard.isAddressRejected(new AddressException("Missing final '@domain'"))).isTrue();

        assertThat(EmailFailureGuard.isAddressRejected(rejected(451, "451 try later"))).isFalse();
        assertThat(EmailFailureGuard.isAddressRejected(rejected(550, "550 5.7.1 sending limit reached"))).isFalse();
        assertThat(EmailFailureGuard.isAddressRejected(new MailAuthenticationException("bad login"))).isFalse();
        assertThat(EmailFailureGuard.isAddressRejected(
                new MailSendException("down", new java.net.ConnectException("refused")))).isFalse();
    }

    @Test
    void blockedAddressGetsNoEmail() {
        JavaMailSender sender = mock(JavaMailSender.class);
        EmailFailureGuard guard = mock(EmailFailureGuard.class);
        when(guard.isBlocked("a@example.com")).thenReturn(true);

        new EmailGatewayImpl(sender, guard).send("a@example.com", "Hi", "body");
        assertThat(new EmailTemplateService(null, sender, guard)
                .sendHtmlEmail("a@example.com", "Hi", "x", new EmailContext())).isFalse();
        verifyNoInteractions(sender);
    }

    private static final String FULL = "452-4.2.2 inbox is out of storage space";

    private static MimeMessage report(String from, String action, String reason) throws Exception {
        String raw = """
                From: Mail Delivery Subsystem <%s>
                Message-ID: <b1@test>
                Date: Sat, 26 Dec 2026 07:14:01 +0000
                MIME-Version: 1.0
                Content-Type: multipart/report; report-type=delivery-status; boundary=XX

                --XX
                Content-Type: text/plain

                Delivery failed
                --XX
                Content-Type: message/delivery-status

                Reporting-MTA: dns; out.jellyfish.systems

                Final-Recipient: rfc822; full@example.com
                Action: %s
                Status: 5.0.0
                Diagnostic-Code: smtp; %s
                --XX--
                """.formatted(from, action, reason).replace("\n", "\r\n");
        return new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void countsFinalBouncesFromOurProviderOnly() throws Exception {
        EmailFailureGuard guard = mock(EmailFailureGuard.class);
        BounceMailboxReader reader = new BounceMailboxReader(guard);
        ReflectionTestUtils.setField(reader, "trustedDomains", List.of("jellyfish.systems"));

        reader.count(report("mailer-daemon@bounces.jellyfish.systems", "delayed", FULL));
        reader.count(report("mailer-daemon@evil-jellyfish.systems", "failed", FULL));
        reader.count(report("mailer-daemon@bounces.jellyfish.systems", "failed", "550-5.7.26 sender is unauthenticated"));
        reader.count(report("mailer-daemon@bounces.jellyfish.systems", "failed", "550 high probability of spam"));
        verifyNoInteractions(guard);

        reader.count(report("mailer-daemon@bounces.jellyfish.systems", "failed", FULL));
        verify(guard).record(eq("full@example.com"), contains("out of storage"), eq("bounce:<b1@test>"), any());
    }

    @Test
    void scheduledEmailIsDroppedAfterThreeTries() {
        ScheduledEmailRepository repo = mock(ScheduledEmailRepository.class);
        BookingClient bookings = mock(BookingClient.class);
        when(bookings.getBooking(any())).thenThrow(new RuntimeException("down"));
        ScheduledEmail email = new ScheduledEmail();
        email.setBookingId(UUID.randomUUID());
        email.setUserId(UUID.randomUUID());
        email.setEmailType("CHAPTER_3");
        when(repo.findPendingEmails(any())).thenReturn(List.of(email));
        var scheduler = new EmailSchedulerService(repo, null, bookings, mock(UserClient.class), null);

        scheduler.processScheduledEmails();
        scheduler.processScheduledEmails();
        assertThat(email.isCancelled()).isFalse();
        assertThat(email.getNextAttemptAt()).isNotNull();

        scheduler.processScheduledEmails();
        assertThat(email.isCancelled()).isTrue();
        assertThat(email.isSent()).isFalse();
    }
}
