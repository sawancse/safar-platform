package com.safar.services.service;

import com.safar.services.dto.UploadKycDocumentRequest;
import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.VendorKycDocument;
import com.safar.services.entity.enums.KycVerificationStatus;
import com.safar.services.entity.enums.ServiceListingStatus;
import com.safar.services.repository.ServiceListingRepository;
import com.safar.services.repository.VendorKycDocumentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.safar.services.entity.enums.KycDocumentType;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * KYC document upload + admin verification.
 *
 * Vendor flow: upload to S3 (via media-service) -> POST URL + doc-type to us
 * -> we store row in PENDING. Validator accepts PENDING for the publish gate.
 *
 * Admin flow: see queue of docs, verify (-> VERIFIED) or reject (-> REJECTED
 * with reason). Rejected docs no longer satisfy the publish gate.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class KycDocumentService {

    private final VendorKycDocumentRepository kycRepo;
    private final ServiceListingRepository listingRepo;
    private final IdCheckClient idChecks;
    private final UserClient userClient;

    @Transactional
    public VendorKycDocument upload(UUID listingId, UploadKycDocumentRequest req, UUID vendorUserId) {
        ServiceListing listing = listingRepo.findById(listingId)
                .orElseThrow(() -> new IllegalArgumentException("Listing not found: " + listingId));
        if (!listing.getVendorUserId().equals(vendorUserId)) {
            throw new AccessDeniedException("Listing belongs to another vendor");
        }
        if (req.documentType() == null) throw new IllegalArgumentException("documentType required");
        if (req.documentUrl() == null || req.documentUrl().isBlank())
            throw new IllegalArgumentException("documentUrl required");

        // Replace any existing doc of the same type — vendor reuploads override.
        // FACE_VIDEO is per vendor, not per listing: drop it from ALL of the vendor's listings.
        List<VendorKycDocument> existing = req.documentType() == KycDocumentType.FACE_VIDEO
                ? kycRepo.findByServiceListingIdInAndDocumentType(vendorListingIds(vendorUserId), KycDocumentType.FACE_VIDEO)
                : kycRepo.findByServiceListingIdAndDocumentType(listingId, req.documentType());
        boolean inDraft = req.documentType() == KycDocumentType.FACE_VIDEO
                ? listingRepo.findByVendorUserId(vendorUserId).stream()
                        .allMatch(l -> l.getStatus() == ServiceListingStatus.DRAFT)
                : listing.getStatus() == ServiceListingStatus.DRAFT;
        existing.forEach(d -> checkReplaceable(d, inDraft));

        // Check the number before the old document is replaced, so a refused one changes nothing.
        String number = req.documentNumber() == null ? null : req.documentNumber().trim();
        IdCheckClient.Result check = autoCheck(req.documentType(), number, req, vendorUserId);
        existing.forEach(d -> kycRepo.deleteById(d.getId()));

        LocalDate expires = req.expiresAt();
        if (expires == null && check != null && check.validTill() != null) {
            try { expires = LocalDate.parse(check.validTill()); } catch (Exception ignored) { /* keep null */ }
        }
        VendorKycDocument doc = VendorKycDocument.builder()
                .serviceListingId(listingId)
                .documentType(req.documentType())
                .documentUrl(req.documentUrl())
                .documentNumber(number == null || number.isEmpty() ? null : number)
                .verificationStatus(KycVerificationStatus.PENDING)
                .expiresAt(expires)
                .build();
        if (check != null) {
            doc.setCheckOutcome(check.outcome());
            doc.setCheckProvider(check.provider());
            doc.setCheckMessage(Boolean.FALSE.equals(check.nameMatches())
                    ? "Name on record differs from the vendor's name" : check.message());
            doc.setCheckNameOnRecord(check.nameOnRecord());
            doc.setCheckNameMatches(check.nameMatches());
            doc.setCheckedAt(OffsetDateTime.now());
        }

        VendorKycDocument saved = kycRepo.save(doc);
        log.info("KYC doc uploaded: listing={} type={} status=PENDING", listingId, req.documentType());
        return saved;
    }

    /**
     * PAN and driving licence numbers are checked as they are uploaded. A number the
     * issuer says doesn't exist (or an expired licence) is refused with a clear message.
     * Anything else (passed, name differs, service down, no number given) is saved with
     * the result for our team, who still approve every document.
     * Returns null for document types that have no automatic check.
     */
    IdCheckClient.Result autoCheck(KycDocumentType type, String number, UploadKycDocumentRequest req, UUID vendorUserId) {
        if (type != KycDocumentType.PAN && type != KycDocumentType.DRIVING_LICENSE) return null;
        if (number == null || number.isEmpty()) {
            return new IdCheckClient.Result("SKIPPED", false, null, null, "No number given, so it was not checked", null, null);
        }
        String name = req.holderName() != null && !req.holderName().isBlank() ? req.holderName().trim() : vendorName(vendorUserId);
        IdCheckClient.Result r;
        if (type == KycDocumentType.PAN) {
            String pan = number.toUpperCase(java.util.Locale.ROOT);
            if (!pan.matches("[A-Z]{5}[0-9]{4}[A-Z]")) throw new IllegalArgumentException("Please enter a valid 10-character PAN, like ABCDE1234F");
            r = idChecks.pan(vendorUserId, pan, name);
            if (r.refused()) throw new IllegalArgumentException("We couldn't verify this PAN: " + r.message());
        } else {
            String dl = number.toUpperCase(java.util.Locale.ROOT).replaceAll("[\\s-]", "");
            if (!dl.matches("[A-Z]{2}[0-9]{2}[0-9A-Z]{7,14}")) {
                throw new IllegalArgumentException("Please enter your driving licence number as printed, like KA0120190001234");
            }
            if (req.dateOfBirth() == null) {
                return new IdCheckClient.Result("SKIPPED", false, null, null,
                        "No date of birth given, so the licence was not checked", null, null);
            }
            r = idChecks.drivingLicence(vendorUserId, dl, req.dateOfBirth(), name);
            if (r.refused()) throw new IllegalArgumentException("We couldn't verify this driving licence: " + r.message());
        }
        log.info("KYC {} auto-check for vendor {}: {}{}", type, vendorUserId, r.outcome(),
                Boolean.FALSE.equals(r.nameMatches()) ? " (name differs)" : "");
        return r;
    }

    private String vendorName(UUID vendorUserId) {
        UserClient.UserInfo u = userClient.getUser(vendorUserId);
        return u == null || u.name() == null || u.name().isBlank() ? null : u.name();
    }

    /**
     * Once our team has a document, the vendor can't silently swap it:
     * - REJECTED: always replaceable (that's how the vendor fixes it).
     * - VERIFIED: locked; a change has to go through support.
     * - PENDING: replaceable only while the listing is still a DRAFT, i.e. before it
     *   was submitted. After submission it is in the review queue and stays as sent.
     * A document type the vendor never uploaded can always be added; it lands PENDING
     * in the admin KYC review queue.
     */
    static void checkReplaceable(VendorKycDocument doc, boolean listingInDraft) {
        KycVerificationStatus s = doc.getVerificationStatus();
        if (s == KycVerificationStatus.REJECTED) return;
        String what = doc.getDocumentType() == KycDocumentType.FACE_VIDEO ? "face video"
                : com.safar.services.config.GlobalExceptionHandler.kycLabel(doc.getDocumentType());
        if (s == KycVerificationStatus.VERIFIED) {
            throw new IllegalStateException("Your " + what
                    + " is already verified and can't be replaced. Contact support if it needs to change.");
        }
        if (!listingInDraft) {
            throw new IllegalStateException("Your " + what
                    + " is being reviewed by our team. You can upload a new one if they ask for it.");
        }
    }

    // ── Admin review of individual documents ──────────────────

    /** Listing statuses that mean "admin approved it at least once". */
    private static boolean approvedOnce(ServiceListingStatus s) {
        return s == ServiceListingStatus.VERIFIED || s == ServiceListingStatus.PAUSED
                || s == ServiceListingStatus.SUSPENDED;
    }

    /**
     * Approving a listing accepts the documents the admin reviewed with it: its
     * PENDING documents, plus the vendor's face video, become VERIFIED. Documents
     * the admin already rejected stay rejected.
     */
    @Transactional
    public void verifyPendingOnApproval(ServiceListing listing, UUID adminUserId) {
        List<VendorKycDocument> docs = new ArrayList<>(kycRepo.findByServiceListingIdAndVerificationStatus(
                listing.getId(), KycVerificationStatus.PENDING));
        findVendorFaceVideo(listing.getVendorUserId())
                .filter(d -> d.getVerificationStatus() == KycVerificationStatus.PENDING
                        && !d.getServiceListingId().equals(listing.getId()))
                .ifPresent(docs::add);
        for (VendorKycDocument d : docs) {
            d.setVerificationStatus(KycVerificationStatus.VERIFIED);
            d.setVerifiedAt(OffsetDateTime.now());
            d.setVerifiedBy(adminUserId);
            d.setRejectionReason(null);
        }
        kycRepo.saveAll(docs);
        if (!docs.isEmpty()) log.info("Listing {} approved: {} KYC docs verified", listing.getId(), docs.size());
    }

    /**
     * Documents waiting for (or past) review on listings the admin already approved
     * once (live, paused, suspended): e.g. a face video recorded later, or a new copy
     * after a rejection. Drafts and listings in PENDING_REVIEW are left out; those are
     * reviewed together with the listing.
     */
    @Transactional(readOnly = true)
    public List<AdminKycDocRow> adminQueue(KycVerificationStatus status) {
        List<VendorKycDocument> docs = kycRepo.findByVerificationStatusOrderByUploadedAtDesc(status);
        if (docs.isEmpty()) return List.of();
        java.util.Map<UUID, ServiceListing> listings = new java.util.HashMap<>();
        listingRepo.findAllById(docs.stream().map(VendorKycDocument::getServiceListingId).distinct().toList())
                .forEach(l -> listings.put(l.getId(), l));
        List<AdminKycDocRow> rows = new ArrayList<>();
        for (VendorKycDocument d : docs) {
            ServiceListing l = listings.get(d.getServiceListingId());
            if (l == null) continue;
            boolean approved = d.getDocumentType() == KycDocumentType.FACE_VIDEO
                    ? listingRepo.findByVendorUserId(l.getVendorUserId()).stream()
                            .anyMatch(x -> approvedOnce(x.getStatus()))
                    : approvedOnce(l.getStatus());
            if (!approved) continue;
            rows.add(new AdminKycDocRow(d.getId(), l.getId(), l.getVendorUserId(), l.getBusinessName(),
                    l.getVendorSlug(), l.getServiceType(), l.getStatus().name(),
                    d.getDocumentType().name(), d.getDocumentUrl(), d.getDocumentNumber(),
                    d.getVerificationStatus().name(), d.getRejectionReason(), d.getUploadedAt(),
                    d.getCheckOutcome(), d.getCheckProvider(), d.getCheckMessage()));
        }
        return rows;
    }

    public record AdminKycDocRow(UUID id, UUID listingId, UUID vendorUserId, String businessName,
                                 String vendorSlug, String serviceType, String listingStatus,
                                 String documentType, String documentUrl, String documentNumber,
                                 String verificationStatus, String rejectionReason,
                                 OffsetDateTime uploadedAt,
                                 String checkOutcome, String checkProvider, String checkMessage) {}

    @Transactional(readOnly = true)
    public List<VendorKycDocument> listForListing(UUID listingId, UUID requesterUserId, boolean isAdmin) {
        ServiceListing listing = listingRepo.findById(listingId)
                .orElseThrow(() -> new IllegalArgumentException("Listing not found: " + listingId));
        if (!isAdmin && !listing.getVendorUserId().equals(requesterUserId)) {
            throw new AccessDeniedException("Cannot view another vendor's KYC docs");
        }
        List<VendorKycDocument> docs = new ArrayList<>(kycRepo.findByServiceListingId(listingId).stream()
                .filter(d -> d.getDocumentType() != KycDocumentType.FACE_VIDEO)
                .toList());
        // The vendor's single face video, whichever listing it was recorded on.
        findVendorFaceVideo(listing.getVendorUserId()).ifPresent(docs::add);
        return docs;
    }

    // ── Face video: one per vendor ─────────────────────────────

    @Transactional(readOnly = true)
    public Optional<VendorKycDocument> findVendorFaceVideo(UUID vendorUserId) {
        List<UUID> ids = vendorListingIds(vendorUserId);
        if (ids.isEmpty()) return Optional.empty();
        return kycRepo.findByServiceListingIdInAndDocumentType(ids, KycDocumentType.FACE_VIDEO).stream()
                .max(Comparator.comparing(VendorKycDocument::getUploadedAt,
                        Comparator.nullsFirst(Comparator.naturalOrder())));
    }

    /** Vendor-level upload: anchored to the vendor's oldest listing. */
    @Transactional
    public VendorKycDocument uploadVendorFaceVideo(UUID vendorUserId, String url, String code) {
        ServiceListing anchor = listingRepo.findByVendorUserId(vendorUserId).stream()
                .min(Comparator.comparing(ServiceListing::getCreatedAt,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .orElseThrow(() -> new IllegalArgumentException("Create a service listing first"));
        return upload(anchor.getId(),
                new UploadKycDocumentRequest(KycDocumentType.FACE_VIDEO, url, code, null), vendorUserId);
    }

    private List<UUID> vendorListingIds(UUID vendorUserId) {
        return listingRepo.findByVendorUserId(vendorUserId).stream().map(ServiceListing::getId).toList();
    }

    @Transactional
    public VendorKycDocument verify(UUID docId, UUID adminUserId) {
        VendorKycDocument doc = kycRepo.findById(docId)
                .orElseThrow(() -> new IllegalArgumentException("Doc not found: " + docId));
        doc.setVerificationStatus(KycVerificationStatus.VERIFIED);
        doc.setVerifiedAt(OffsetDateTime.now());
        doc.setVerifiedBy(adminUserId);
        doc.setRejectionReason(null);
        return kycRepo.save(doc);
    }

    @Transactional
    public VendorKycDocument reject(UUID docId, UUID adminUserId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Rejection reason required");
        }
        VendorKycDocument doc = kycRepo.findById(docId)
                .orElseThrow(() -> new IllegalArgumentException("Doc not found: " + docId));
        doc.setVerificationStatus(KycVerificationStatus.REJECTED);
        doc.setVerifiedAt(OffsetDateTime.now());
        doc.setVerifiedBy(adminUserId);
        doc.setRejectionReason(reason);
        return kycRepo.save(doc);
    }
}
