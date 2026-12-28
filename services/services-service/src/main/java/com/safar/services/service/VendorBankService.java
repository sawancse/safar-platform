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
 * Where a vendor is paid: a bank account (with a cancelled cheque / passbook
 * proof) or a UPI ID (with a screenshot from the UPI app). Admin verifies or
 * rejects it.
 *
 * Rules:
 *  - A vendor can't submit a listing for review without payout details that
 *    aren't REJECTED (ServiceListingService.submit).
 *  - Admin can't approve a listing until the vendor's payout details are VERIFIED
 *    (ServiceListingService.approve).
 *  - Any change to method / holder / number / IFSC / UPI ID / proof sends it back to PENDING.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class VendorBankService {

    static final Pattern IFSC = Pattern.compile("^[A-Z]{4}0[A-Z0-9]{6}$");
    static final Pattern ACCOUNT = Pattern.compile("^\\d{9,18}$");
    /** name@handle. The handle has no dot, which also keeps email addresses out. */
    static final Pattern UPI_ID = Pattern.compile("^[a-z0-9._-]{2,100}@[a-z][a-z0-9]{1,49}$");
    static final Pattern HOLDER = Pattern.compile("^[\\p{L} .'&()-]{2,120}$");

    public record SaveRequest(String accountHolderName, String accountNumber, String confirmAccountNumber,
                              String ifsc, String bankName, String branch, String proofUrl,
                              String method, String upiId) {}

    private final VendorBankAccountRepository repo;

    // ── Vendor ──────────────────────────────────────────────

    @Transactional(readOnly = true)
    public Optional<VendorBankAccount> forVendor(UUID vendorUserId) {
        return repo.findByVendorUserId(vendorUserId);
    }

    @Transactional
    public VendorBankAccount save(UUID vendorUserId, SaveRequest req) {
        if (req == null) throw new IllegalArgumentException("Payout details are required");
        // Older pages don't send a method: they only know bank accounts
        String method = req.method() == null || req.method().isBlank() ? VendorBankAccount.BANK
                : req.method().trim().toUpperCase(Locale.ROOT);
        boolean upi = VendorBankAccount.UPI.equals(method);
        if (!upi && !VendorBankAccount.BANK.equals(method)) {
            throw new IllegalArgumentException("Choose a bank account or UPI");
        }
        String holder = squash(req.accountHolderName());
        String proof = req.proofUrl() == null ? "" : req.proofUrl().trim();
        String number = null, ifsc = null, upiId = null;

        if (holder.isEmpty() || !HOLDER.matcher(holder).matches()) {
            throw new IllegalArgumentException(upi ? "Enter the account holder name exactly as your UPI app shows it"
                    : "Enter the account holder name exactly as on the bank account");
        }
        if (upi) {
            upiId = cleanUpiId(req.upiId());
        } else {
            number = digits(req.accountNumber());
            ifsc = req.ifsc() == null ? "" : req.ifsc().trim().toUpperCase(Locale.ROOT);
            if (!ACCOUNT.matcher(number).matches()) {
                throw new IllegalArgumentException("Account number must be 9 to 18 digits");
            }
            if (!number.equals(digits(req.confirmAccountNumber()))) {
                throw new IllegalArgumentException("Account numbers don't match");
            }
            if (!IFSC.matcher(ifsc).matches()) {
                throw new IllegalArgumentException("Enter a valid 11-character IFSC (e.g. HDFC0001234)");
            }
        }
        if (!proof.matches("^https?://\\S+$")) {
            throw new IllegalArgumentException(upi ? "Upload a screenshot from your UPI app showing your name and UPI ID"
                    : "Upload a cancelled cheque or passbook photo");
        }

        VendorBankAccount acc = repo.findByVendorUserId(vendorUserId).orElse(null);
        boolean changed = acc == null
                || !method.equals(acc.getMethod())
                || !holder.equals(acc.getAccountHolderName())
                || !Objects.equals(number, acc.getAccountNumber())
                || !Objects.equals(ifsc, acc.getIfsc())
                || !Objects.equals(upiId, acc.getUpiId())
                || !proof.equals(acc.getProofUrl());
        if (acc == null) {
            acc = VendorBankAccount.builder().vendorUserId(vendorUserId).build();
        }
        acc.setMethod(method);
        acc.setAccountHolderName(holder);
        acc.setAccountNumber(number);
        acc.setAccountLast4(number == null ? null : number.substring(number.length() - 4));
        acc.setIfsc(ifsc);
        acc.setUpiId(upiId);
        acc.setBankName(upi ? null : trimTo(req.bankName(), 120));
        acc.setBranch(upi ? null : trimTo(req.branch(), 160));
        acc.setProofUrl(proof);
        if (changed) {
            acc.setStatus(VendorBankAccount.PENDING);
            acc.setRejectionReason(null);
            acc.setVerifiedBy(null);
            acc.setVerifiedAt(null);
        }
        VendorBankAccount saved = repo.save(acc);
        log.info("Vendor {} saved payout details: {} status={}", vendorUserId, masked(saved), saved.getStatus());
        return saved;
    }

    // ── Gates used by the listing lifecycle ────────────────

    /** For submit: bank details entered and not rejected. */
    public void requireSubmittable(UUID vendorUserId) {
        VendorBankAccount acc = repo.findByVendorUserId(vendorUserId).orElse(null);
        if (acc == null) {
            throw new IllegalStateException("Add your bank account or UPI ID, with its proof, before submitting");
        }
        if (VendorBankAccount.REJECTED.equals(acc.getStatus())) {
            throw new IllegalStateException("Your payout details were rejected"
                    + (acc.getRejectionReason() != null ? " (" + acc.getRejectionReason() + ")" : "")
                    + " — update them before submitting");
        }
    }

    /** For admin approve: bank account verified. */
    public void requireVerified(UUID vendorUserId) {
        VendorBankAccount acc = repo.findByVendorUserId(vendorUserId).orElse(null);
        if (acc == null) throw new IllegalStateException("This vendor hasn't added payout details yet");
        if (!VendorBankAccount.VERIFIED.equals(acc.getStatus())) {
            throw new IllegalStateException("Verify the vendor's payout details first (currently " + acc.getStatus() + ")");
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
        log.info("Admin {} verified payout details {} of vendor {}", adminUserId, masked(acc), vendorUserId);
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
        log.info("Admin {} rejected payout details of vendor {}: {}", adminUserId, vendorUserId, acc.getRejectionReason());
        return repo.save(acc);
    }

    private VendorBankAccount mustExist(UUID vendorUserId) {
        return repo.findByVendorUserId(vendorUserId)
                .orElseThrow(() -> new IllegalArgumentException("No payout details for this vendor"));
    }

    /** Lower-cased and checked. */
    static String cleanUpiId(String raw) {
        String id = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!UPI_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Enter a valid UPI ID (e.g. name@ybl). A phone number alone is not a UPI ID");
        }
        return id;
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

    /** Masked for the vendor's own view and for logs: "XXXXXX1234" or "98XXXX@ybl". */
    public static String masked(VendorBankAccount a) {
        if (VendorBankAccount.UPI.equals(a.getMethod())) {
            String id = Objects.requireNonNullElse(a.getUpiId(), "");
            int at = id.indexOf('@');
            return at < 0 ? "XXXX" : id.substring(0, Math.min(2, at)) + "XXXX" + id.substring(at);
        }
        return "XXXXXX" + Objects.requireNonNullElse(a.getAccountLast4(), "");
    }

    /** Do both vendors get paid to the same place? */
    static boolean sameDestination(VendorBankAccount a, VendorBankAccount b) {
        if (a.getUpiId() != null) return a.getUpiId().equalsIgnoreCase(b.getUpiId());
        return a.getAccountNumber() != null && a.getIfsc() != null
                && a.getAccountNumber().equals(b.getAccountNumber()) && a.getIfsc().equalsIgnoreCase(b.getIfsc());
    }
}
