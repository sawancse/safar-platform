package com.safar.user.verification;

import java.time.LocalDate;

/**
 * {@code kyc.verification.provider=none}: nothing is checked automatically. Every
 * check is UNAVAILABLE, so nothing is marked verified and our team reviews it all.
 */
public class NoIdVerificationProvider implements IdVerificationProvider {

    private static final String MSG = "Automatic checks are off; our team will verify this";

    @Override public String name() { return "none"; }
    @Override public CheckResult verifyPan(String pan, String name, LocalDate dob) { return CheckResult.unavailable(MSG); }
    @Override public CheckResult startAadhaarOtp(String aadhaarNumber) { return CheckResult.unavailable(MSG); }
    @Override public CheckResult confirmAadhaarOtp(String reference, String otp) { return CheckResult.unavailable(MSG); }
    @Override public CheckResult verifyBankAccount(String a, String ifsc, String name) { return CheckResult.unavailable(MSG); }
    @Override public CheckResult verifyGstin(String gstin) { return CheckResult.unavailable(MSG); }
    @Override public CheckResult verifyDrivingLicence(String n, LocalDate dob) { return CheckResult.unavailable(MSG); }
    @Override public CheckResult faceMatch(String selfieUrl, String idPhotoUrl) { return CheckResult.unavailable(MSG); }
}
