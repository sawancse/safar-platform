package com.safar.auth.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;

@Slf4j
@Service
@RequiredArgsConstructor
public class OtpService {

    private final StringRedisTemplate redis;
    private final JavaMailSender mailSender;
    private final Msg91Client msg91Client;

    @Value("${otp.expiry-minutes:10}")
    private int otpExpiryMinutes;

    @Value("${spring.mail.username:sawank.sit@gmail.com}")
    private String fromEmail;

    @Value("${otp.dev-mode:false}")
    private boolean devMode;

    @Value("${otp.provider:log}")
    private String otpProvider; // "log" | "msg91"

    // Wrong guesses allowed per issued OTP, after which it is discarded
    @Value("${otp.max-verify-attempts:5}")
    private int maxVerifyAttempts = 5;

    private static final String OTP_PREFIX    = "otp:";
    private static final String RATE_PREFIX   = "otp:rate:";
    private static final String TRY_PREFIX    = "otp:attempts:";
    private static final String DEV_OTP       = "123456";
    private static final int    MAX_ATTEMPTS  = 3;
    private static final int    MAX_CONFIRM_SENDS = 5;  // per user per hour, leaves room to fix a typo

    /**
     * Send OTP via configured provider.
     * @return true if SMS was delivered (or dev mode), false if delivery failed
     */
    public boolean sendOtp(String phone) {
        checkRateLimit(phone);

        String otp = generateOtp();
        storeOtp(phone, otp);

        if ("msg91".equalsIgnoreCase(otpProvider)) {
            boolean sent = msg91Client.sendOtp(phone, otp);
            if (sent) {
                log.info("OTP sent to {} via MSG91", maskPhone(phone));
                return true;
            } else {
                log.warn("MSG91 delivery failed for {}, OTP still stored in Redis", maskPhone(phone));
                return false;
            }
        } else {
            log.info("OTP for {}: {} (provider=log)", phone, otp);
            return true; // dev/log mode always "succeeds"
        }
    }

    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 6) return "***";
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 3);
    }

    public void sendEmailOtp(String email) {
        checkRateLimit(email);

        String otp = generateOtp();
        storeOtp(email, otp);

        try {
            SimpleMailMessage msg = new SimpleMailMessage();
            msg.setFrom(fromEmail);
            msg.setTo(email);
            msg.setSubject("Your BhramanKaro OTP: " + otp);
            msg.setText("Your BhramanKaro verification code is: " + otp
                    + "\n\nThis code expires in " + otpExpiryMinutes + " minutes."
                    + "\n\nIf you didn't request this, please ignore this email."
                    + "\n\n— BhramanKaro Team");
            mailSender.send(msg);
            log.info("Email OTP sent to {}", email);
        } catch (Exception e) {
            log.error("Failed to send email OTP to {}: {}", email, e.getMessage(), e);
        }
    }

    public void sendWhatsAppOtp(String phone) {
        checkRateLimit(phone);

        String otp = generateOtp();
        storeOtp(phone, otp);

        // In production: send via WhatsApp Business API (Meta Cloud API)
        // Requires WhatsApp Business Account + approved message template
        // WhatsApp Business API template: "Your BhramanKaro verification code is: {{1}}. Valid for {{2}} minutes."
        log.info("WhatsApp OTP requested for {} but not sent: WhatsApp Business API is not connected", maskPhone(phone));
    }

    /** Verify and consume in one step (single-call flows: password reset, forgot PIN). */
    public boolean verifyOtp(String identifier, String submittedOtp) {
        if (!isOtpValid(identifier, submittedOtp)) {
            return false;
        }
        consumeOtp(identifier);
        return true;
    }

    /**
     * Check the OTP without consuming it. Signup submits the same code twice (once to
     * discover the user is new, again with name + second identifier), so the caller
     * must call {@link #consumeOtp} only once login/signup has succeeded.
     */
    public boolean isOtpValid(String identifier, String submittedOtp) {
        // Dev mode: always accept 123456
        if (devMode && DEV_OTP.equals(submittedOtp)) {
            log.info("Dev mode: accepted OTP {} for {}", DEV_OTP, identifier);
            return true;
        }
        String otpKey = OTP_PREFIX + normalize(identifier);
        String tryKey = TRY_PREFIX + normalize(identifier);

        // Count the guess before comparing so parallel requests cannot exceed the limit
        Long tries = redis.opsForValue().increment(tryKey);
        if (tries != null && tries == 1) {
            redis.expire(tryKey, Duration.ofMinutes(otpExpiryMinutes));
        }
        if (tries != null && tries <= maxVerifyAttempts) {
            String stored = redis.opsForValue().get(otpKey);
            if (stored != null && stored.equals(submittedOtp)) {
                redis.delete(tryKey);
                return true;
            }
            if (tries < maxVerifyAttempts) {
                return false;
            }
        }
        redis.delete(otpKey);
        throw new IllegalStateException("Too many incorrect attempts. Please request a new code.");
    }

    public void consumeOtp(String identifier) {
        redis.delete(OTP_PREFIX + normalize(identifier));
        redis.delete(RATE_PREFIX + normalize(identifier));
    }

    private void storeOtp(String identifier, String otp) {
        redis.delete(TRY_PREFIX + normalize(identifier));
        redis.opsForValue().set(
                OTP_PREFIX + normalize(identifier),
                otp,
                Duration.ofMinutes(otpExpiryMinutes)
        );
    }

    /** Account lookup ignores email case, so limits must too (A@x.com == a@x.com). */
    private static String normalize(String identifier) {
        return identifier == null ? "" : identifier.trim().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Code that proves a signed-in user can read this inbox. Kept apart from login codes, so
     * neither can be used in place of the other, and tied to the user who asked for it.
     */
    public void sendEmailConfirmCode(java.util.UUID userId, String email) {
        checkRateLimit("email-confirm:" + userId, MAX_CONFIRM_SENDS);
        String key = confirmKey(userId, email);
        String otp = generateOtp();
        storeOtp(key, otp);
        try {
            sendPlainEmail(email, "Confirm your email for BhramanKaro",
                    "Your code to confirm this email on BhramanKaro is: " + otp
                    + "\n\nEnter it on the BhramanKaro website within " + otpExpiryMinutes + " minutes."
                    + "\nNever share this code with anyone, not even someone who says they are from BhramanKaro."
                    + "\n\nIf you didn't ask for this, please ignore this email."
                    + "\n\n— BhramanKaro Team");
        } catch (org.springframework.mail.MailException e) {
            redis.delete(OTP_PREFIX + normalize(key));
            log.warn("Could not send an email confirmation code: {}", e.getMessage());
            throw new EmailConfirmException("We couldn't send an email to that address. Check the spelling and try again.");
        }
    }

    public boolean verifyEmailConfirmCode(java.util.UUID userId, String email, String code) {
        return verifyOtp(confirmKey(userId, email), code);
    }

    /** Warns the previous, working address in case the owner didn't make the change. */
    public void sendEmailChangedNotice(String oldEmail) {
        try {
            sendPlainEmail(oldEmail, "Your BhramanKaro email was changed",
                    "The email address on your BhramanKaro account was changed, so we will no longer write to you here."
                    + "\n\nIf you didn't do this, reply to this email straight away."
                    + "\n\n— BhramanKaro Team");
        } catch (org.springframework.mail.MailException e) {
            log.warn("Could not send the email-changed notice: {}", e.getMessage());
        }
    }

    private void sendPlainEmail(String to, String subject, String text) {
        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setFrom(fromEmail);
        msg.setTo(to);
        msg.setSubject(subject);
        msg.setText(text);
        mailSender.send(msg);
    }

    private static String confirmKey(java.util.UUID userId, String email) {
        return "email-confirm:" + userId + ":" + email;
    }

    private void checkRateLimit(String identifier) {
        checkRateLimit(identifier, MAX_ATTEMPTS);
    }

    private void checkRateLimit(String identifier, int max) {
        String key = RATE_PREFIX + normalize(identifier);
        Long count = redis.opsForValue().increment(key);
        if (count == 1) {
            redis.expire(key, Duration.ofHours(1));
        }
        if (count > max) {
            throw new IllegalStateException(
                    "Too many OTP requests. Try again in 1 hour.");
        }
    }

    private String generateOtp() {
        // Never log the code: anyone who can read the log could sign in with it.
        return String.format("%06d", new SecureRandom().nextInt(1_000_000));
    }
}
