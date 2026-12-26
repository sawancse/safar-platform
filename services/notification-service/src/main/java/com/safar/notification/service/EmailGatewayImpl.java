package com.safar.notification.service;

import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class EmailGatewayImpl implements EmailGateway {

    private final JavaMailSender mailSender;
    private final EmailFailureGuard failureGuard;

    @Value("${notification.from-email}")
    private String fromEmail;

    @Value("${notification.from-name:BhramanKaro}")
    private String fromName;

    @Override
    public void send(String to, String subject, String body) {
        if (to == null || to.isBlank()) {
            log.warn("No recipient email — skipping: subject={}", subject);
            return;
        }
        if (failureGuard.isBlocked(to)) {
            log.info("Email to {} skipped, address keeps failing | subject: {}", to, subject);
            return;
        }
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
            helper.setFrom(fromEmail, fromName);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(body, true);
            mailSender.send(message);
            log.info("Email sent to {} | subject: {}", to, subject);
        } catch (Exception e) {
            failureGuard.recordSendFailure(to, e);
            log.error("Failed to send email to {}: {}", to, e.getMessage(), e);
        }
    }
}
