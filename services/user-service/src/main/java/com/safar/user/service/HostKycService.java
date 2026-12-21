package com.safar.user.service;

import com.safar.user.dto.*;
import com.safar.user.entity.HostKyc;
import com.safar.user.entity.enums.KycStatus;
import com.safar.user.repository.HostKycRepository;
import com.safar.user.repository.ProfileRepository;
import com.safar.user.agreement.PartnerAgreement;
import com.safar.user.agreement.PartnerAgreementService;
import com.safar.user.agreement.PartnerAgreementTemplate;
import com.safar.user.verification.IdVerificationService;
import com.safar.user.verification.IdVerificationService.Verdict;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class HostKycService {

    private final HostKycRepository kycRepository;
    private final FraudCheckService fraudCheckService;
    private final TrustScoreService trustScoreService;
    private final ProfileRepository profileRepository;
    private final IdVerificationService idChecks;
    private final PartnerAgreementService agreements;

    /** Minimum gap between two Aadhaar OTP requests. */
    static final int OTP_RESEND_SECONDS = 30;

    public HostKycDto getKyc(UUID userId) {
        HostKyc kyc = kycRepository.findByUserId(userId)
                .orElseGet(() -> {
                    HostKyc created = HostKyc.builder().userId(userId).build();
                    return kycRepository.save(created);
                });
        return toDto(kyc);
    }

    @Transactional
    public HostKycDto updateIdentity(UUID userId, UpdateKycIdentityRequest req) {
        // Run fraud check before saving
        FraudCheckService.FraudCheckResult fraudResult = fraudCheckService.checkForFraud(
                userId, req.aadhaarNumber(), req.panNumber(), null);
        if (fraudResult.blocked()) {
            throw new IllegalStateException("Verification blocked: " + String.join("; ", fraudResult.flags()));
        }
        // Update fraud risk score on profile
        profileRepository.findById(userId).ifPresent(profile -> {
            profile.setFraudRiskScore(fraudResult.riskScore());
            profileRepository.save(profile);
        });

        HostKyc kyc = getOrCreate(userId);
        String name = req.fullLegalName().trim();
        boolean nameChanged = !name.equals(kyc.getFullLegalName());
        boolean panChanged = nameChanged || !req.panNumber().equals(kyc.getPanNumber())
                || !Objects.equals(req.dateOfBirth(), kyc.getDateOfBirth());
        boolean aadhaarChanged = nameChanged || !req.aadhaarNumber().equals(kyc.getAadhaarNumber());
        checkDocumentsEditable(kyc, (panChanged || aadhaarChanged) && kyc.getFullLegalName() != null, false);

        kyc.setFullLegalName(name);
        kyc.setDateOfBirth(req.dateOfBirth());
        kyc.setAadhaarNumber(req.aadhaarNumber());
        kyc.setPanNumber(req.panNumber());

        // PAN: checked now; a PAN that doesn't exist or belongs to someone else is refused.
        if (panChanged || !Boolean.TRUE.equals(kyc.getPanVerified())) {
            Verdict v = idChecks.pan(userId, req.panNumber(), name, req.dateOfBirth());
            kyc.setVerificationProvider(v.provider());
            if (v.refused()) {
                throw new IllegalArgumentException("We couldn't verify this PAN: " + v.result().message());
            }
            if (Boolean.FALSE.equals(v.nameMatches())) {
                throw new IllegalArgumentException("The name on this PAN doesn't match the name you entered. "
                        + "Enter your full name exactly as it appears on your PAN card.");
            }
            kyc.setPanVerified(v.passed());
            kyc.setPanVerifiedAt(v.passed() ? OffsetDateTime.now() : null);
            kyc.setPanNameOnRecord(v.result().nameOnRecord());
            note(kyc, "PAN", v.unavailable() ? "not checked automatically (" + v.result().message() + ")" : null);
        }

        // Aadhaar: confirmed by an OTP to the Aadhaar-linked mobile (confirmAadhaarOtp).
        if (aadhaarChanged) {
            kyc.setAadhaarVerified(false);
            kyc.setAadhaarVerifiedAt(null);
            kyc.setAadhaarNameOnRecord(null);
            kyc.setAadhaarOtpRef(null);
            kyc.setAadhaarOtpSentAt(null);
        }
        if (!Boolean.TRUE.equals(kyc.getAadhaarVerified()) && !otpRecentlySent(kyc)) {
            startAadhaarOtp(userId, kyc);
        }
        recomputeStatus(kyc);
        HostKycDto dto = toDto(kycRepository.save(kyc));
        // Recalculate trust score after identity update
        trustScoreService.calculateTrustScore(userId);
        return dto;
    }

    @Transactional
    public HostKycDto updateAddress(UUID userId, UpdateKycAddressRequest req) {
        HostKyc kyc = getOrCreate(userId);
        kyc.setAddressLine1(req.addressLine1());
        kyc.setAddressLine2(req.addressLine2());
        kyc.setCity(req.city());
        kyc.setState(req.state());
        kyc.setPincode(req.pincode());
        recomputeStatus(kyc);
        return toDto(kycRepository.save(kyc));
    }

    @Transactional
    public HostKycDto updateBank(UUID userId, UpdateKycBankRequest req) {
        // Run fraud check for duplicate bank account
        FraudCheckService.FraudCheckResult fraudResult = fraudCheckService.checkForFraud(
                userId, null, null, req.bankAccountNumber());
        if (fraudResult.blocked()) {
            throw new IllegalStateException("Verification blocked: " + String.join("; ", fraudResult.flags()));
        }
        // Update fraud risk score on profile
        profileRepository.findById(userId).ifPresent(profile -> {
            profile.setFraudRiskScore(Math.max(profile.getFraudRiskScore(), fraudResult.riskScore()));
            profileRepository.save(profile);
        });

        HostKyc kyc = getOrCreate(userId);
        boolean changed = !req.bankAccountNumber().equals(kyc.getBankAccountNumber())
                || !req.bankIfsc().equals(kyc.getBankIfsc())
                || !req.bankAccountName().equals(kyc.getBankAccountName());
        kyc.setBankAccountName(req.bankAccountName());
        kyc.setBankAccountNumber(req.bankAccountNumber());
        kyc.setBankIfsc(req.bankIfsc());
        kyc.setBankName(req.bankName());
        if (changed || !Boolean.TRUE.equals(kyc.getBankVerified())) {
            Verdict v = idChecks.bank(userId, req.bankAccountNumber(), req.bankIfsc(), req.bankAccountName(),
                    kyc.getFullLegalName(), kyc.getBusinessName());
            kyc.setVerificationProvider(v.provider());
            if (v.refused()) {
                throw new IllegalArgumentException("We couldn't verify this bank account: " + v.result().message()
                        + ". Please check the account number and IFSC.");
            }
            // Payouts need bankVerified; a name that differs (joint or business account) waits for our team.
            kyc.setBankVerified(v.passed());
            kyc.setBankVerifiedAt(v.passed() ? OffsetDateTime.now() : null);
            kyc.setBankNameOnRecord(v.result().nameOnRecord());
            note(kyc, "Bank", Boolean.FALSE.equals(v.nameMatches())
                    ? "the account holder's name at the bank differs from your KYC name; our team will check it"
                    : v.unavailable() ? "not checked automatically (" + v.result().message() + ")" : null);
        }
        recomputeStatus(kyc);
        HostKycDto dto = toDto(kycRepository.save(kyc));
        // Recalculate trust score after bank update
        trustScoreService.calculateTrustScore(userId);
        return dto;
    }

    @Transactional
    public HostKycDto updateBusiness(UUID userId, UpdateKycBusinessRequest req) {
        HostKyc kyc = getOrCreate(userId);
        String gstin = req.gstin() == null || req.gstin().isBlank() ? null : req.gstin().trim().toUpperCase();
        boolean changed = !Objects.equals(gstin, kyc.getGstin());
        kyc.setGstin(gstin);
        kyc.setBusinessName(req.businessName());
        kyc.setBusinessType(req.businessType());
        if (gstin == null) {
            kyc.setGstVerified(false);
            kyc.setGstNameOnRecord(null);
            note(kyc, "GST", null);
        } else if (changed || !Boolean.TRUE.equals(kyc.getGstVerified())) {
            if (!gstin.matches("[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]")) {
                throw new IllegalArgumentException("Please enter a valid 15-character GSTIN");
            }
            Verdict v = idChecks.gstin(userId, gstin);
            kyc.setVerificationProvider(v.provider());
            if (v.refused()) throw new IllegalArgumentException("We couldn't verify this GSTIN: " + v.result().message());
            kyc.setGstVerified(v.passed());
            kyc.setGstNameOnRecord(v.result().nameOnRecord());
            note(kyc, "GST", v.unavailable() ? "not checked automatically (" + v.result().message() + ")" : null);
        }
        return toDto(kycRepository.save(kyc));
    }

    @Transactional
    public HostKycDto updateDocuments(UUID userId, String aadhaarFrontUrl, String aadhaarBackUrl,
                                       String panUrl, String selfieUrl,
                                       String faceVideoUrl, String faceVideoCode) {
        HostKyc kyc = getOrCreate(userId);
        checkDocumentsEditable(kyc, aadhaarFrontUrl != null || aadhaarBackUrl != null
                || panUrl != null || selfieUrl != null, faceVideoUrl != null);
        if (aadhaarFrontUrl != null) kyc.setAadhaarFrontUrl(aadhaarFrontUrl);
        if (aadhaarBackUrl != null) kyc.setAadhaarBackUrl(aadhaarBackUrl);
        if (panUrl != null) kyc.setPanUrl(panUrl);
        if (selfieUrl != null) kyc.setSelfieUrl(selfieUrl);
        if (faceVideoUrl != null) {
            kyc.setFaceVideoUrl(faceVideoUrl);
            kyc.setFaceVideoCode(faceVideoCode);
            // A new recording needs a fresh admin review
            kyc.setFaceVideoStatus("PENDING");
            kyc.setFaceVideoReviewedAt(null);
            kyc.setFaceVideoReviewedBy(null);
            kyc.setFaceVideoRejectReason(null);
        }
        if (selfieUrl != null || aadhaarFrontUrl != null) runFaceMatch(userId, kyc);
        log.info("Host KYC documents updated for user {}", userId);
        return toDto(kycRepository.save(kyc));
    }

    /**
     * Once KYC is submitted (under review) or verified, the documents the team
     * reviewed can't be swapped silently. Hosts whose KYC was rejected, or who
     * haven't submitted yet, can change anything.
     *
     * The face video is the exception that lets verified hosts add one later: it
     * can be recorded if there is none yet, or if the team rejected the last one.
     * Either way it goes in as PENDING and shows in the admin face-video queue.
     */
    static void checkDocumentsEditable(HostKyc kyc, boolean changesIdDocs, boolean changesFaceVideo) {
        KycStatus s = kyc.getStatus();
        boolean locked = s == KycStatus.SUBMITTED || s == KycStatus.VERIFIED;
        if (!locked) return;
        String why = s == KycStatus.VERIFIED ? "already verified" : "being reviewed by our team";
        if (changesIdDocs) {
            throw new IllegalStateException("Your KYC documents are " + why
                    + " and can't be replaced. Contact support if something needs to change.");
        }
        if (changesFaceVideo && kyc.getFaceVideoUrl() != null && !"REJECTED".equals(kyc.getFaceVideoStatus())) {
            throw new IllegalStateException("APPROVED".equals(kyc.getFaceVideoStatus())
                    ? "Your face video is already approved and can't be replaced. Contact support if it needs to change."
                    : "Your face video is being reviewed by our team. You can record a new one if they ask for it.");
        }
    }

    /** Sends (again) the Aadhaar OTP for the number already saved. */
    @Transactional
    public HostKycDto sendAadhaarOtp(UUID userId) {
        HostKyc kyc = getOrCreate(userId);
        if (kyc.getAadhaarNumber() == null) throw new IllegalStateException("Save your Aadhaar number first");
        if (Boolean.TRUE.equals(kyc.getAadhaarVerified())) throw new IllegalStateException("Your Aadhaar is already verified");
        if (otpRecentlySent(kyc)) {
            throw new IllegalStateException("Please wait " + OTP_RESEND_SECONDS + " seconds before asking for another OTP");
        }
        startAadhaarOtp(userId, kyc);
        return toDto(kycRepository.save(kyc));
    }

    @Transactional
    public HostKycDto confirmAadhaarOtp(UUID userId, String otp) {
        HostKyc kyc = getOrCreate(userId);
        if (Boolean.TRUE.equals(kyc.getAadhaarVerified())) return toDto(kyc);
        if (otp == null || !otp.trim().matches("\\d{4,8}")) throw new IllegalArgumentException("Enter the OTP sent to your mobile");
        if (kyc.getAadhaarOtpRef() == null) throw new IllegalStateException("Ask for an OTP first");
        Verdict v = idChecks.confirmAadhaarOtp(userId, kyc.getAadhaarOtpRef(), otp.trim(), kyc.getFullLegalName());
        kyc.setVerificationProvider(v.provider());
        if (v.unavailable()) {
            throw new IllegalStateException("We couldn't reach the Aadhaar service. Please try again in a few minutes.");
        }
        if (v.refused()) throw new IllegalArgumentException(v.result().message());
        if (Boolean.FALSE.equals(v.nameMatches())) {
            throw new IllegalArgumentException("The name on your Aadhaar doesn't match the name you entered. "
                    + "Correct your name to match your Aadhaar, then verify again.");
        }
        kyc.setAadhaarVerified(true);
        kyc.setAadhaarVerifiedAt(OffsetDateTime.now());
        kyc.setAadhaarNameOnRecord(v.result().nameOnRecord());
        kyc.setAadhaarOtpRef(null);
        note(kyc, "Aadhaar", null);
        runFaceMatch(userId, kyc);
        recomputeStatus(kyc);
        HostKycDto dto = toDto(kycRepository.save(kyc));
        trustScoreService.calculateTrustScore(userId);
        return dto;
    }

    private void startAadhaarOtp(UUID userId, HostKyc kyc) {
        Verdict v = idChecks.startAadhaarOtp(userId, kyc.getAadhaarNumber());
        kyc.setVerificationProvider(v.provider());
        if (v.refused()) throw new IllegalArgumentException(v.result().message());
        if (v.unavailable()) {
            kyc.setAadhaarOtpRef(null);
            note(kyc, "Aadhaar", "not checked automatically (" + v.result().message() + ")");
            return;
        }
        kyc.setAadhaarOtpRef(v.result().reference());
        kyc.setAadhaarOtpSentAt(OffsetDateTime.now());
    }

    private static boolean otpRecentlySent(HostKyc kyc) {
        return kyc.getAadhaarOtpRef() != null && kyc.getAadhaarOtpSentAt() != null
                && kyc.getAadhaarOtpSentAt().isAfter(OffsetDateTime.now().minusSeconds(OTP_RESEND_SECONDS));
    }

    /** Selfie vs the photo on the Aadhaar card. Never blocks; a low score is a note for our team. */
    private void runFaceMatch(UUID userId, HostKyc kyc) {
        if (kyc.getSelfieUrl() == null || kyc.getAadhaarFrontUrl() == null) return;
        Verdict v = idChecks.faceMatch(userId, kyc.getSelfieUrl(), kyc.getAadhaarFrontUrl());
        kyc.setFaceMatchScore(v.result().score());
        note(kyc, "Face", v.refused() ? "the selfie doesn't seem to match the Aadhaar photo" : null);
    }

    /** One line per check ("Bank: ..."); null text removes that check's line. */
    static void note(HostKyc kyc, String key, String text) {
        Map<String, String> lines = new LinkedHashMap<>();
        if (kyc.getCheckNotes() != null) {
            for (String l : kyc.getCheckNotes().split("\n")) {
                int i = l.indexOf(": ");
                if (i > 0) lines.put(l.substring(0, i), l.substring(i + 2));
            }
        }
        if (text == null) lines.remove(key); else lines.put(key, text);
        String joined = lines.entrySet().stream().map(e -> e.getKey() + ": " + e.getValue())
                .reduce((a, b) -> a + "\n" + b).orElse(null);
        kyc.setCheckNotes(joined != null && joined.length() > 1000 ? joined.substring(0, 1000) : joined);
    }

    @Transactional
    public HostKycDto submit(UUID userId) {
        HostKyc kyc = getOrCreate(userId);
        if (kyc.getFullLegalName() == null || kyc.getAadhaarNumber() == null || kyc.getPanNumber() == null) {
            throw new IllegalStateException("Identity details are required before submitting KYC");
        }
        if (kyc.getAadhaarFrontUrl() == null || kyc.getAadhaarBackUrl() == null) {
            throw new IllegalStateException("Aadhaar document images (front and back) are required");
        }
        if (kyc.getPanUrl() == null) {
            throw new IllegalStateException("PAN card image is required");
        }
        boolean faceVideoOk = kyc.getFaceVideoUrl() != null && !"REJECTED".equals(kyc.getFaceVideoStatus());
        if (kyc.getSelfieUrl() == null && !faceVideoOk) {
            throw new IllegalStateException(kyc.getFaceVideoUrl() != null
                    ? "Your face video was not accepted. Record a new one or upload a selfie with your ID"
                    : "A selfie with your ID or a face video is required for identity verification");
        }
        if (kyc.getBankAccountNumber() == null || kyc.getBankIfsc() == null) {
            throw new IllegalStateException("Bank details are required before submitting KYC");
        }
        kyc.setStatus(KycStatus.SUBMITTED);
        kyc.setSubmittedAt(OffsetDateTime.now());
        ensureHostAgreement(kyc);
        log.info("Host KYC submitted for user {}", userId);
        return toDto(kycRepository.save(kyc));
    }

    /**
     * Derive KYC status from which sections are actually complete, instead of
     * relying on strict step-by-step transitions. The old linear flow (identity →
     * address → bank) stranded hosts who completed steps out of order: e.g. saving
     * bank while still ADDRESS_PENDING set bankVerified=true but skipped the
     * SUBMITTED promotion, leaving a fully-verified host stuck at BANK_PENDING and
     * invisible to the admin review queue. Recomputing from completeness is
     * order-independent and idempotent. Admin decisions (VERIFIED/REJECTED) are
     * terminal and never overwritten here.
     */
    private void recomputeStatus(HostKyc kyc) {
        if (kyc.getStatus() == KycStatus.VERIFIED || kyc.getStatus() == KycStatus.REJECTED) {
            return;
        }
        // Steps count as done once the details are in. The *Verified flags only come from
        // real checks, and our team approves the KYC with those results in front of them.
        boolean identityDone = kyc.getFullLegalName() != null && kyc.getAadhaarNumber() != null
                && kyc.getPanNumber() != null;
        boolean addressDone = kyc.getAddressLine1() != null && kyc.getCity() != null
                && kyc.getPincode() != null;
        boolean bankDone = kyc.getBankAccountNumber() != null && kyc.getBankIfsc() != null;

        KycStatus next;
        if (identityDone && addressDone && bankDone) {
            next = KycStatus.SUBMITTED;
        } else if (identityDone && addressDone) {
            next = KycStatus.BANK_PENDING;
        } else if (identityDone) {
            next = KycStatus.ADDRESS_PENDING;
        } else {
            next = KycStatus.NOT_STARTED;
        }
        KycStatus before = kyc.getStatus();
        kyc.setStatus(next);
        if (next == KycStatus.SUBMITTED && kyc.getSubmittedAt() == null) {
            kyc.setSubmittedAt(OffsetDateTime.now());
        }
        if (next == KycStatus.SUBMITTED && before != KycStatus.SUBMITTED) ensureHostAgreement(kyc);
    }

    /**
     * The host partner agreement is created automatically once KYC is submitted, filled
     * in from the KYC details. Hosts who submitted earlier get theirs the first time they
     * open their agreements.
     */
    @Transactional
    public void ensureHostAgreementIfDue(UUID userId) {
        kycRepository.findByUserId(userId)
                .filter(k -> k.getStatus() == KycStatus.SUBMITTED || k.getStatus() == KycStatus.VERIFIED)
                .ifPresent(this::ensureHostAgreement);
    }

    private void ensureHostAgreement(HostKyc k) {
        if (k.getFullLegalName() == null || k.getFullLegalName().isBlank()) return;
        var profile = profileRepository.findByUserId(k.getUserId()).orElse(null);
        String pan = k.getPanNumber();
        String panMasked = pan != null && pan.length() == 10 ? "XXXXXX" + pan.substring(6) : null;
        String address = java.util.stream.Stream.of(k.getAddressLine1(), k.getAddressLine2(), k.getCity(), k.getState(), k.getPincode())
                .filter(x -> x != null && !x.isBlank()).reduce((a, b) -> a + ", " + b).orElse(null);
        agreements.ensure(k.getUserId(), PartnerAgreement.PartnerType.HOST, new PartnerAgreementTemplate.Details(
                k.getFullLegalName(), k.getBusinessName(), panMasked, address,
                profile != null ? profile.getPhone() : null, profile != null ? profile.getEmail() : null, null), null);
    }

    // Admin endpoints
    @Transactional
    public HostKycDto approve(UUID kycId, UUID adminId) {
        HostKyc kyc = kycRepository.findById(kycId)
                .orElseThrow(() -> new java.util.NoSuchElementException("KYC not found"));
        kyc.setStatus(KycStatus.VERIFIED);
        kyc.setVerifiedAt(OffsetDateTime.now());
        kyc.setVerifiedBy(adminId);
        kyc.setRejectedAt(null);
        kyc.setRejectionReason(null);
        log.info("Host KYC {} approved by admin {}", kycId, adminId);
        HostKycDto dto = toDto(kycRepository.save(kyc));
        // Recalculate trust score after KYC approval
        trustScoreService.calculateTrustScore(kyc.getUserId());
        return dto;
    }

    @Transactional
    public HostKycDto reject(UUID kycId, UUID adminId, String reason) {
        HostKyc kyc = kycRepository.findById(kycId)
                .orElseThrow(() -> new java.util.NoSuchElementException("KYC not found"));
        kyc.setStatus(KycStatus.REJECTED);
        kyc.setRejectedAt(OffsetDateTime.now());
        kyc.setRejectionReason(reason);
        kyc.setVerifiedBy(adminId);
        log.info("Host KYC {} rejected by admin {}: {}", kycId, adminId, reason);
        return toDto(kycRepository.save(kyc));
    }

    /** Admin decision on the face video only; the overall KYC status is untouched. */
    @Transactional
    public HostKycDto reviewFaceVideo(UUID kycId, UUID adminId, boolean approved, String reason) {
        HostKyc kyc = kycRepository.findById(kycId)
                .orElseThrow(() -> new java.util.NoSuchElementException("KYC not found"));
        if (kyc.getFaceVideoUrl() == null) {
            throw new IllegalStateException("This host has not recorded a face video");
        }
        if (!approved && (reason == null || reason.isBlank())) {
            throw new IllegalStateException("A reason is required to reject the face video");
        }
        kyc.setFaceVideoStatus(approved ? "APPROVED" : "REJECTED");
        kyc.setFaceVideoReviewedAt(OffsetDateTime.now());
        kyc.setFaceVideoReviewedBy(adminId);
        kyc.setFaceVideoRejectReason(approved ? null : reason.trim());
        log.info("Host KYC {} face video {} by admin {}", kycId, kyc.getFaceVideoStatus(), adminId);
        return toDto(kycRepository.save(kyc));
    }

    public List<HostKycDto> getPendingKycs() {
        return kycRepository.findByStatus(KycStatus.SUBMITTED).stream()
                .map(this::toDto).toList();
    }

    public List<HostKycDto> getAllKycs(String status) {
        if ("FACE_VIDEO".equals(status)) {
            return kycRepository.findByFaceVideoUrlIsNotNull().stream()
                    .map(this::toDto).toList();
        }
        if (status != null && !status.isBlank()) {
            KycStatus kycStatus = KycStatus.valueOf(status);
            return kycRepository.findByStatus(kycStatus).stream()
                    .map(this::toDto).toList();
        }
        // Include hosts who recorded a face video even if they haven't started the rest
        return kycRepository.findByStatusNotOrFaceVideoUrlIsNotNull(KycStatus.NOT_STARTED).stream()
                .map(this::toDto).toList();
    }

    public KycAdminDetailDto getKycAdminDetail(UUID kycId) {
        HostKyc kyc = kycRepository.findById(kycId)
                .orElseThrow(() -> new java.util.NoSuchElementException("KYC not found: " + kycId));

        var profile = profileRepository.findById(kyc.getUserId()).orElse(null);

        int trustScore = profile != null && profile.getTrustScore() != null ? profile.getTrustScore() : 0;
        String trustBadge = trustScoreService.getTrustBadge(trustScore);
        String verificationLevel = profile != null && profile.getVerificationLevel() != null
                ? profile.getVerificationLevel() : "UNVERIFIED";
        int fraudRiskScore = profile != null && profile.getFraudRiskScore() != null
                ? profile.getFraudRiskScore() : 0;
        String hostType = profile != null && profile.getHostType() != null
                ? profile.getHostType() : "INDIVIDUAL";
        String residentStatus = profile != null && profile.getResidentStatus() != null
                ? profile.getResidentStatus() : "RESIDENT";

        // Run live fraud check
        FraudCheckService.FraudCheckResult fraudResult = fraudCheckService.checkForFraud(
                kyc.getUserId(), kyc.getAadhaarNumber(), kyc.getPanNumber(), kyc.getBankAccountNumber());

        return new KycAdminDetailDto(
                toDto(kyc), trustScore, trustBadge, verificationLevel,
                fraudRiskScore, fraudResult.flags(), hostType, residentStatus
        );
    }

    @Transactional
    public List<HostKycDto> bulkApprove(List<UUID> kycIds, UUID adminId) {
        return kycIds.stream().map(kycId -> approve(kycId, adminId)).toList();
    }

    @Transactional
    public List<HostKyc> checkExpiredVerifications() {
        List<HostKyc> verified = kycRepository.findByStatus(KycStatus.VERIFIED);
        List<HostKyc> expired = new ArrayList<>();
        OffsetDateTime oneYearAgo = OffsetDateTime.now().minusYears(1);

        for (HostKyc kyc : verified) {
            if (kyc.getVerifiedAt() != null && kyc.getVerifiedAt().isBefore(oneYearAgo)) {
                kyc.setStatus(KycStatus.SUBMITTED); // reset to require re-verification
                kyc.setBankVerified(false); // bank needs re-verification annually
                kycRepository.save(kyc);
                expired.add(kyc);
                log.info("KYC expired for user {}, reset to SUBMITTED for re-verification", kyc.getUserId());
            }
        }
        return expired;
    }

    private HostKyc getOrCreate(UUID userId) {
        return kycRepository.findByUserId(userId)
                .orElseGet(() -> kycRepository.save(HostKyc.builder().userId(userId).build()));
    }

    private int calcCompletion(HostKyc k) {
        int pct = 0;
        if (k.getFullLegalName() != null && k.getAadhaarNumber() != null && k.getPanNumber() != null) pct += 30;
        if (k.getAddressLine1() != null && k.getCity() != null && k.getPincode() != null) pct += 20;
        if (k.getBankAccountNumber() != null && k.getBankIfsc() != null) pct += 30;
        if (k.getStatus() == KycStatus.SUBMITTED) pct += 10;
        if (k.getStatus() == KycStatus.VERIFIED) pct = 100;
        if (k.getGstin() != null && !k.getGstin().isBlank()) pct += 10;
        return Math.min(100, pct);
    }

    private HostKycDto toDto(HostKyc k) {
        // Mask sensitive numbers for display
        String maskedAadhaar = k.getAadhaarNumber() != null && k.getAadhaarNumber().length() == 12
                ? "XXXX XXXX " + k.getAadhaarNumber().substring(8) : k.getAadhaarNumber();
        String maskedAccount = k.getBankAccountNumber() != null && k.getBankAccountNumber().length() > 4
                ? "XXXX" + k.getBankAccountNumber().substring(k.getBankAccountNumber().length() - 4)
                : k.getBankAccountNumber();

        // Pull contact info from the user profile so admin can identify whose KYC this is.
        var profile = profileRepository.findByUserId(k.getUserId()).orElse(null);
        String hostName = profile != null ? profile.getName() : null;
        String hostPhone = profile != null ? profile.getPhone() : null;
        String hostEmail = profile != null ? profile.getEmail() : null;

        return new HostKycDto(
                k.getId(), k.getUserId(), k.getStatus().name(),
                hostName, hostPhone, hostEmail,
                k.getFullLegalName(), k.getDateOfBirth(),
                maskedAadhaar, k.getAadhaarVerified(),
                k.getPanNumber(), k.getPanVerified(),
                k.getAadhaarFrontUrl(), k.getAadhaarBackUrl(),
                k.getPanUrl(), k.getSelfieUrl(),
                k.getFaceVideoUrl(), k.getFaceVideoCode(),
                k.getFaceVideoStatus(), k.getFaceVideoReviewedAt(), k.getFaceVideoRejectReason(),
                k.getAddressLine1(), k.getAddressLine2(),
                k.getCity(), k.getState(), k.getPincode(),
                k.getBankAccountName(), maskedAccount,
                k.getBankIfsc(), k.getBankName(), k.getBankVerified(),
                k.getGstin(), k.getGstVerified(),
                k.getBusinessName(), k.getBusinessType(),
                k.getSubmittedAt(), k.getVerifiedAt(), k.getRejectedAt(),
                k.getRejectionReason(), calcCompletion(k),
                k.getVerificationProvider(),
                k.getAadhaarOtpRef() != null && !Boolean.TRUE.equals(k.getAadhaarVerified()),
                k.getPanNameOnRecord(), k.getAadhaarNameOnRecord(), k.getBankNameOnRecord(),
                k.getGstNameOnRecord(), k.getFaceMatchScore(), k.getCheckNotes()
        );
    }
}
