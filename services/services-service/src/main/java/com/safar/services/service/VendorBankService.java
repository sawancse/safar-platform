package com.safar.services.service;

import com.safar.services.entity.VendorBankAccount;
import com.safar.services.repository.VendorBankAccountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Vendor payout bank account: vendor enters it (with a cancelled cheque /
 * passbook proof), admin verifies or rejects it.
 *
 * Rules:
 *  - A vendor can't submit a listing for review without a bank account that
 *    isn't REJECTED (ServiceListingService.submit).
 *  - Admin can't approve a listing until the vendor's bank account is VERIFIED
 *    (ServiceListingService.approve).
 *  - Any change to holder / number / IFSC / proof sends it back to PENDING.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class VendorBankService {

    static final Pattern IFSC = Pattern.compile("^[A-Z]{4}0[A-Z0-9]{6}$");
    static final Pattern ACCOUNT = Pattern.compile("^\\d{9,18}$");
    static final Pattern HOLDER = Pattern.compile("^[\\p{L} .'&()-]{2,120}$");

    public record SaveRequest(String accountHolderName, String accountNumber, String confirmAccountNumber,
                              String ifsc, String bankName, String branch, String proofUrl) {}

    private final VendorBankAccountRepository repo;

    // ── Vendor ──────────────────────────────────────────────

    @Transactional(readOnly = true)
    public Optional<VendorBankAccount> forVendor(UUID vendorUserId) {
        return repo.findByVendorUserId(vendorUserId);
    }

    @Transactional
    public VendorBankAccount save(UUID vendorUserId, SaveRequest req) {
        if (req == null) throw new IllegalArgumentException("Bank details are required");
        String holder = squash(req.accountHolderName());
        String number = digits(req.accountNumber());
        String confirm = digits(req.confirmAccountNumber());
        String ifsc = req.ifsc() == null ? "" : req.ifsc().trim().toUpperCase(Locale.ROOT);
        String proof = req.proofUrl() == null ? "" : req.proofUrl().trim();

        if (holder.isEmpty() || !HOLDER.matcher(holder).matches()) {
            throw new IllegalArgumentException("Enter the account holder name exactly as on the bank account");
        }
        if (!ACCOUNT.matcher(number).matches()) {
            throw new IllegalArgumentException("Account number must be 9 to 18 digits");
        }
        if (!number.equals(confirm)) {
            throw new IllegalArgumentException("Account numbers don't match");
        }
        if (!IFSC.matcher(ifsc).matches()) {
            throw new IllegalArgumentException("Enter a valid 11-character IFSC (e.g. HDFC0001234)");
        }
        if (!proof.matches("^https?://\\S+$")) {
            throw new IllegalArgumentException("Upload a cancelled cheque or passbook photo");
        }

        VendorBankAccount acc = repo.findByVendorUserId(vendorUserId).orElse(null);
        boolean changed = acc == null
                || !holder.equals(acc.getAccountHolderName())
                || !number.equals(acc.getAccountNumber())
                || !ifsc.equals(acc.getIfsc())
                || !proof.equals(acc.getProofUrl());
        if (acc == null) {
            acc = VendorBankAccount.builder().vendorUserId(vendorUserId).build();
        }
        acc.setAccountHolderName(holder);
        acc.setAccountNumber(number);
        acc.setAccountLast4(number.substring(number.length() - 4));
        acc.setIfsc(ifsc);
        acc.setBankName(trimTo(req.bankName(), 120));
        acc.setBranch(trimTo(req.branch(), 160));
        acc.setProofUrl(proof);
        if (changed) {
            acc.setStatus(VendorBankAccount.PENDING);
            acc.setRejectionReason(null);
            acc.setVerifiedBy(null);
            acc.setVerifiedAt(null);
        }
        VendorBankAccount saved = repo.save(acc);
        log.info("Vendor {} saved bank account ****{} ifsc={} status={}", vendorUserId,
                saved.getAccountLast4(), saved.getIfsc(), saved.getStatus());
        return saved;
    }

    // ── Gates used by the listing lifecycle ────────────────

    /** For submit: bank details entered and not rejected. */
    public void requireSubmittable(UUID vendorUserId) {
        VendorBankAccount acc = repo.findByVendorUserId(vendorUserId).orElse(null);
        if (acc == null) {
            throw new IllegalStateException("Add your bank account and a cancelled cheque / passbook photo before submitting");
        }
        if (VendorBankAccount.REJECTED.equals(acc.getStatus())) {
            throw new IllegalStateException("Your bank details were rejected"
                    + (acc.getRejectionReason() != null ? " (" + acc.getRejectionReason() + ")" : "")
                    + " — update them before submitting");
        }
    }

    /** For admin approve: bank account verified. */
    public void requireVerified(UUID vendorUserId) {
        VendorBankAccount acc = repo.findByVendorUserId(vendorUserId).orElse(null);
        if (acc == null) throw new IllegalStateException("This vendor hasn't added bank details yet");
        if (!VendorBankAccount.VERIFIED.equals(acc.getStatus())) {
            throw new IllegalStateException("Verify the vendor's bank account first (currently " + acc.getStatus() + ")");
        }
    }

    // ── Admin ───────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<VendorBankAccount> listByStatus(String status) {
        return repo.findByStatusOrderByUpdatedAtAsc(status.toUpperCase(Locale.ROOT));
    }

    @Transactional
    public VendorBankAccount verify(UUID vendorUserId, UUID adminUserId) {
        VendorBankAccount acc = mustExist(vendorUserId);
        acc.setStatus(VendorBankAccount.VERIFIED);
        acc.setRejectionReason(null);
        acc.setVerifiedBy(adminUserId);
        acc.setVerifiedAt(OffsetDateTime.now());
        log.info("Admin {} verified bank account ****{} of vendor {}", adminUserId, acc.getAccountLast4(), vendorUserId);
        return repo.save(acc);
    }

    @Transactional
    public VendorBankAccount reject(UUID vendorUserId, UUID adminUserId, String reason) {
        if (reason == null || reason.isBlank()) throw new IllegalArgumentException("A reason is required");
        VendorBankAccount acc = mustExist(vendorUserId);
        acc.setStatus(VendorBankAccount.REJECTED);
        acc.setRejectionReason(reason.trim().length() > 500 ? reason.trim().substring(0, 500) : reason.trim());
        acc.setVerifiedBy(adminUserId);
        acc.setVerifiedAt(OffsetDateTime.now());
        log.info("Admin {} rejected bank account of vendor {}: {}", adminUserId, vendorUserId, acc.getRejectionReason());
        return repo.save(acc);
    }

    private VendorBankAccount mustExist(UUID vendorUserId) {
        return repo.findByVendorUserId(vendorUserId)
                .orElseThrow(() -> new IllegalArgumentException("No bank details for this vendor"));
    }

    // ── helpers ─────────────────────────────────────────────

    static String digits(String s) {
        return s == null ? "" : s.replaceAll("[\\s-]", "");
    }

    private static String squash(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ");
    }

    private static String trimTo(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    /** Masked number for the vendor's own view, e.g. "XXXXXX1234". */
    public static String masked(VendorBankAccount a) {
        return "XXXXXX" + Objects.requireNonNullElse(a.getAccountLast4(), "");
    }
}
