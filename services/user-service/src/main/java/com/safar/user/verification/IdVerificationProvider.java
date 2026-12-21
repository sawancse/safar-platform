package com.safar.user.verification;

import java.time.LocalDate;

/**
 * One identity-check vendor (Cashfree, Surepass, HyperVerge, Digio, ...) or the test
 * provider. Implementations call the vendor and translate its answer into a
 * {@link CheckResult}; they never decide what the result means for KYC, and they
 * never throw for a "no" answer: INVALID is a normal result. Network or vendor
 * failures come back as UNAVAILABLE so KYC can carry on and leave the item for our team.
 *
 * Selected by {@code kyc.verification.provider} (see {@link IdVerificationService}).
 */
public interface IdVerificationProvider {

    /** Short id stored with every check, e.g. "sandbox" or "cashfree". */
    String name();

    /** PAN number + the name the person typed (vendors return the name on record and/or a match flag). */
    CheckResult verifyPan(String pan, String name, LocalDate dateOfBirth);

    /** Sends an OTP to the mobile linked to this Aadhaar. {@code reference} carries the vendor's request id. */
    CheckResult startAadhaarOtp(String aadhaarNumber);

    /** Confirms the OTP; on success {@code nameOnRecord} is the name on Aadhaar (null if the vendor gives none). */
    CheckResult confirmAadhaarOtp(String reference, String otp);

    /** Bank account check (penny drop or account lookup); {@code nameOnRecord} is the name at the bank. */
    CheckResult verifyBankAccount(String accountNumber, String ifsc, String name);

    /** GSTIN lookup; {@code nameOnRecord} is the legal name of the business. */
    CheckResult verifyGstin(String gstin);

    /** Driving licence lookup against Sarathi/Parivahan records. */
    CheckResult verifyDrivingLicence(String licenceNumber, LocalDate dateOfBirth);

    /** Compares the face in a selfie with the photo on an ID; {@code score} is 0..1. */
    CheckResult faceMatch(String selfieUrl, String idPhotoUrl);
}
