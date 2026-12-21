package com.safar.user.verification;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Runs identity checks through the configured provider, compares names, records every
 * call in {@code users.id_verification_checks} and caps attempts per person per day
 * (real vendors charge per call, and the cap stops anyone probing numbers).
 *
 * {@code kyc.verification.provider}: sandbox (test values, default) | none (no automatic
 * checks). A real vendor is added as another {@link IdVerificationProvider} here.
 */
@Service
@Slf4j
public class IdVerificationService {

    public enum CheckType { PAN, AADHAAR_OTP_START, AADHAAR_OTP_CONFIRM, BANK, GSTIN, DRIVING_LICENCE, FACE_MATCH }

    /** A provider's answer plus our name comparison (null = no name to compare). */
    public record Verdict(CheckResult result, Boolean nameMatches, String provider) {
        public boolean passed() { return result.isValid() && !Boolean.FALSE.equals(nameMatches); }
        public boolean refused() { return result.isInvalid(); }
        public boolean unavailable() { return result.outcome() == CheckResult.Outcome.UNAVAILABLE; }
    }

    private final IdVerificationProvider provider;
    private final IdVerificationCheckRepository checks;
    private final int dailyLimit;
    /** Saves each check in its own transaction, so a refused check that makes KYC throw is still logged and counted. */
    private final TransactionTemplate own;

    @org.springframework.beans.factory.annotation.Autowired
    public IdVerificationService(@Value("${kyc.verification.provider:sandbox}") String providerName,
                                 @Value("${kyc.verification.daily-limit:10}") int dailyLimit,
                                 IdVerificationCheckRepository checks, PlatformTransactionManager txManager) {
        this(providerFor(providerName), checks, dailyLimit, requiresNew(txManager));
    }

    /** For tests: a given provider; {@code own} may be null (no separate transaction). */
    public IdVerificationService(IdVerificationProvider provider, IdVerificationCheckRepository checks, int dailyLimit,
                          TransactionTemplate own) {
        this.provider = provider;
        this.checks = checks;
        this.dailyLimit = dailyLimit;
        this.own = own;
        log.info("Identity checks use provider '{}'", provider.name());
    }

    private static TransactionTemplate requiresNew(PlatformTransactionManager tm) {
        TransactionTemplate t = new TransactionTemplate(tm);
        t.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return t;
    }

    static IdVerificationProvider providerFor(String name) {
        return switch (name == null ? "" : name.trim().toLowerCase(Locale.ROOT)) {
            case "sandbox", "" -> new SandboxIdVerificationProvider();
            case "none", "off" -> new NoIdVerificationProvider();
            default -> throw new IllegalStateException("Unknown kyc.verification.provider '" + name
                    + "' (use sandbox or none until a vendor adapter is added)");
        };
    }

    public String providerName() { return provider.name(); }

    public Verdict pan(UUID userId, String pan, String name, LocalDate dob) {
        return run(userId, CheckType.PAN, last4(pan), () -> provider.verifyPan(pan, name, dob), name);
    }

    public Verdict startAadhaarOtp(UUID userId, String aadhaar) {
        return run(userId, CheckType.AADHAAR_OTP_START, last4(aadhaar), () -> provider.startAadhaarOtp(aadhaar));
    }

    public Verdict confirmAadhaarOtp(UUID userId, String reference, String otp, String expectedName) {
        return run(userId, CheckType.AADHAAR_OTP_CONFIRM, null,
                () -> provider.confirmAadhaarOtp(reference, otp), expectedName);
    }

    /** Bank names often differ from the KYC name, so any of the given names may match. */
    public Verdict bank(UUID userId, String account, String ifsc, String nameGiven, String... otherNames) {
        String[] names = new String[otherNames.length + 1];
        names[0] = nameGiven;
        System.arraycopy(otherNames, 0, names, 1, otherNames.length);
        return run(userId, CheckType.BANK, last4(account),
                () -> provider.verifyBankAccount(account, ifsc, nameGiven), names);
    }

    public Verdict gstin(UUID userId, String gstin) {
        return run(userId, CheckType.GSTIN, gstin, () -> provider.verifyGstin(gstin));
    }

    public Verdict drivingLicence(UUID userId, String number, LocalDate dob, String expectedName) {
        return run(userId, CheckType.DRIVING_LICENCE, last4(number),
                () -> provider.verifyDrivingLicence(number, dob), expectedName);
    }

    public Verdict faceMatch(UUID userId, String selfieUrl, String idPhotoUrl) {
        return run(userId, CheckType.FACE_MATCH, null, () -> provider.faceMatch(selfieUrl, idPhotoUrl));
    }

    /** {@code expectedNames}: the name(s) the person gave; a match with any of them counts. */
    private Verdict run(UUID userId, CheckType type, String masked, Supplier<CheckResult> call,
                        String... expectedNames) {
        long used = checks.countByUserIdAndCheckTypeAndCreatedAtAfter(userId, type.name(),
                OffsetDateTime.now().minusHours(24));
        if (used >= dailyLimit) {
            throw new IllegalStateException("Too many verification attempts today. Please try again tomorrow or contact support.");
        }
        CheckResult r;
        try {
            r = call.get();
            if (r == null) r = CheckResult.unavailable("No answer from the verification service");
        } catch (RuntimeException e) {
            log.warn("{} check for user {} failed at provider {}: {}", type, userId, provider.name(), e.toString());
            r = CheckResult.unavailable("The verification service is not responding; our team will check this");
        }
        Boolean nameMatches = null;
        if (r.isValid() && r.nameOnRecord() != null) {
            for (String n : expectedNames) {
                if (n == null || n.isBlank()) continue;
                nameMatches = Boolean.TRUE.equals(nameMatches) || NameMatcher.matches(n, r.nameOnRecord());
            }
        }
        IdVerificationCheck row = IdVerificationCheck.builder()
                .userId(userId).checkType(type.name()).provider(provider.name())
                .outcome(r.outcome().name()).inputMasked(masked)
                .nameOnRecord(r.nameOnRecord()).nameMatches(nameMatches)
                .reference(r.reference()).message(r.message()).score(r.score())
                .build();
        if (own != null) own.executeWithoutResult(t -> checks.save(row));
        else checks.save(row);
        log.info("{} check for user {} via {}: {}{}", type, userId, provider.name(), r.outcome(),
                Boolean.FALSE.equals(nameMatches) ? " (name differs)" : "");
        return new Verdict(r, nameMatches, provider.name());
    }

    static String last4(String s) {
        if (s == null) return null;
        String t = s.replaceAll("\\s", "");
        return t.length() <= 4 ? "****" : "****" + t.substring(t.length() - 4);
    }
}
