package com.safar.user.verification;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Test provider: no vendor, no network, no cost. Lets the whole KYC flow run before a
 * real vendor is chosen. Every result it gives is stored with provider "sandbox", so
 * admins can tell a test check from a real one.
 *
 * Test values (anything else that is well formed passes):
 * <ul>
 *   <li>PAN starting ZZZZZ: not found. PAN starting YYYYY: belongs to someone else (name mismatch).</li>
 *   <li>Aadhaar starting 0 or 1: invalid (real Aadhaar numbers never start with 0 or 1).
 *       OTP: 123456 is right, anything else is wrong. OTPs expire after 10 minutes.</li>
 *   <li>Bank account of only zeros: not found. Account ending 9999: held under another name.</li>
 *   <li>GSTIN starting 00: not found.</li>
 *   <li>Licence ending 0000: not found. Ending 9999: expired.</li>
 *   <li>Face match: a selfie URL containing "mismatch" scores 0.2, others 0.91.</li>
 * </ul>
 */
public class SandboxIdVerificationProvider implements IdVerificationProvider {

    public static final String OTP = "123456";
    private static final long OTP_TTL_SECONDS = 600;

    private final Map<String, Instant> otpRequests = new ConcurrentHashMap<>();

    @Override
    public String name() { return "sandbox"; }

    @Override
    public CheckResult verifyPan(String pan, String name, LocalDate dateOfBirth) {
        String ref = ref();
        if (pan == null || !pan.matches("[A-Z]{5}[0-9]{4}[A-Z]")) return CheckResult.invalid("PAN format is not valid", ref);
        if (pan.startsWith("ZZZZZ")) return CheckResult.invalid("No PAN found with this number", ref);
        if (pan.startsWith("YYYYY")) return CheckResult.valid("SANDBOX OTHER PERSON", ref);
        return CheckResult.valid(name, ref);
    }

    @Override
    public CheckResult startAadhaarOtp(String aadhaarNumber) {
        if (aadhaarNumber == null || !aadhaarNumber.matches("[2-9][0-9]{11}")) {
            return CheckResult.invalid("This Aadhaar number is not valid", null);
        }
        otpRequests.entrySet().removeIf(e -> e.getValue().isBefore(Instant.now()));
        String ref = ref();
        otpRequests.put(ref, Instant.now().plusSeconds(OTP_TTL_SECONDS));
        return new CheckResult(CheckResult.Outcome.VALID, null, ref,
                "OTP sent to your Aadhaar-linked mobile (test mode: use " + OTP + ")", null, null);
    }

    @Override
    public CheckResult confirmAadhaarOtp(String reference, String otp) {
        Instant expires = reference == null ? null : otpRequests.get(reference);
        if (expires == null || expires.isBefore(Instant.now())) {
            return CheckResult.invalid("This OTP has expired. Please request a new one", reference);
        }
        if (!OTP.equals(otp)) return CheckResult.invalid("Wrong OTP. Please check and try again", reference);
        otpRequests.remove(reference);
        return CheckResult.valid(null, reference); // test mode has no name on record to compare
    }

    @Override
    public CheckResult verifyBankAccount(String accountNumber, String ifsc, String name) {
        String ref = ref();
        if (accountNumber == null || accountNumber.matches("0+")) return CheckResult.invalid("No bank account found", ref);
        if (accountNumber.endsWith("9999")) return CheckResult.valid("SANDBOX OTHER PERSON", ref);
        return CheckResult.valid(name, ref);
    }

    @Override
    public CheckResult verifyGstin(String gstin) {
        String ref = ref();
        if (gstin == null || gstin.startsWith("00")) return CheckResult.invalid("No GSTIN found with this number", ref);
        return CheckResult.valid(null, ref);
    }

    @Override
    public CheckResult verifyDrivingLicence(String licenceNumber, LocalDate dateOfBirth) {
        String ref = ref();
        String n = licenceNumber == null ? "" : licenceNumber.replaceAll("[\\s-]", "");
        if (n.endsWith("0000")) return CheckResult.invalid("No driving licence found with this number and date of birth", ref);
        if (n.endsWith("9999")) {
            return new CheckResult(CheckResult.Outcome.INVALID, null, ref, "This driving licence has expired",
                    null, LocalDate.now().minusMonths(2).toString());
        }
        return new CheckResult(CheckResult.Outcome.VALID, null, ref, null, null,
                LocalDate.now().plusYears(5).toString());
    }

    @Override
    public CheckResult faceMatch(String selfieUrl, String idPhotoUrl) {
        double score = selfieUrl != null && selfieUrl.contains("mismatch") ? 0.2 : 0.91;
        return new CheckResult(score >= 0.7 ? CheckResult.Outcome.VALID : CheckResult.Outcome.INVALID,
                null, ref(), score >= 0.7 ? null : "The face does not match the ID photo", score, null);
    }

    private static String ref() {
        return "SBX-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
