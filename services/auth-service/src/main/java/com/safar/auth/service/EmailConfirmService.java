package com.safar.auth.service;

import com.safar.auth.dto.EmailStatusResponse;
import com.safar.auth.entity.User;
import com.safar.auth.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Lets a signed-in user prove their email works, or replace it with one that does. */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailConfirmService {

    private final UserRepository userRepository;
    private final OtpService otpService;
    private final AuthService authService;
    private final RestTemplate restTemplate;

    @Value("${services.notification-service.url}")
    private String notificationServiceUrl;

    public EmailStatusResponse status(UUID userId) {
        User user = find(userId);
        String email = user.getEmail();
        if (email == null || email.isBlank()) return new EmailStatusResponse(null, false, false);
        return new EmailStatusResponse(email, user.getEmailVerifiedAt() != null, isNotWorking(email));
    }

    public void sendCode(UUID userId, String rawEmail) {
        String email = normalize(rawEmail);
        find(userId);
        requireFree(userId, email);
        otpService.sendEmailConfirmCode(userId, email);
    }

    public EmailStatusResponse confirm(UUID userId, String rawEmail, String code) {
        String email = normalize(rawEmail);
        if (!otpService.verifyEmailConfirmCode(userId, email, code)) {
            throw new EmailConfirmException("That code is wrong or has expired. Check the email or ask for a new code.");
        }
        User user = find(userId);
        requireFree(userId, email);

        String oldEmail = user.getEmail();
        boolean replacedVerified = user.getEmailVerifiedAt() != null
                && oldEmail != null && !oldEmail.equalsIgnoreCase(email);
        user.setEmail(email);
        user.setEmailVerifiedAt(OffsetDateTime.now());
        userRepository.save(user);

        authService.syncExistingProfile(user);
        tellNotificationService(email);
        if (replacedVerified) otpService.sendEmailChangedNotice(oldEmail);
        return new EmailStatusResponse(email, true, false);
    }

    private User find(UUID userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new EmailConfirmException("Account not found"));
    }

    private void requireFree(UUID userId, String email) {
        userRepository.findByEmailIgnoreCase(email).filter(u -> !u.getId().equals(userId)).ifPresent(u -> {
            throw new DuplicateAccountException(
                    "This email belongs to another BhramanKaro account. Please use a different one.");
        });
    }

    private boolean isNotWorking(String email) {
        try {
            Map<?, ?> r = restTemplate.postForObject(
                    notificationServiceUrl + "/api/v1/internal/emails/status", Map.of("email", email), Map.class);
            return r != null && Boolean.TRUE.equals(r.get("notWorking"));
        } catch (RuntimeException e) {
            log.warn("Could not check for returned emails: {}", e.getMessage());
            return false;
        }
    }

    private void tellNotificationService(String email) {
        try {
            restTemplate.postForEntity(notificationServiceUrl + "/api/v1/internal/emails/confirmed",
                    Map.of("email", email), Void.class);
        } catch (RuntimeException e) {
            log.warn("Could not clear earlier email failures: {}", e.getMessage());
        }
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
