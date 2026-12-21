package com.safar.user.agreement;

import com.safar.user.agreement.PartnerAgreement.PartnerType;
import com.safar.user.agreement.PartnerAgreement.Status;
import com.safar.user.verification.NameMatcher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * Creates partner agreements automatically (host KYC submitted, vendor/driver listing
 * submitted) and records their electronic acceptance.
 *
 * One live agreement per partner and type: creating again returns the existing one,
 * unless the template version changed, in which case an unsigned old one is replaced
 * and a signed old one stays valid until the new one is signed.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PartnerAgreementService {

    private static final List<Status> LIVE = List.of(Status.PENDING_SIGNATURE, Status.SIGNED);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String REF_CHARS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

    private final PartnerAgreementRepository repo;
    private final PartnerAgreementTemplate template;

    @Transactional
    public PartnerAgreement ensure(UUID userId, PartnerType type, PartnerAgreementTemplate.Details d, String sourceRef) {
        if (d.partnerName() == null || d.partnerName().isBlank()) {
            throw new IllegalArgumentException("A partner name is needed to prepare the agreement");
        }
        List<PartnerAgreement> live = repo.findByUserIdAndPartnerTypeAndStatusIn(userId, type, LIVE);
        boolean current = live.stream().anyMatch(a -> PartnerAgreementTemplate.VERSION.equals(a.getTemplateVersion()));
        if (current) {
            return live.stream().filter(a -> PartnerAgreementTemplate.VERSION.equals(a.getTemplateVersion()))
                    .filter(a -> a.getStatus() == Status.SIGNED).findFirst()
                    .orElseGet(() -> live.stream().filter(a -> PartnerAgreementTemplate.VERSION.equals(a.getTemplateVersion()))
                            .findFirst().orElseThrow());
        }
        // An older unsigned version is no longer offered; an older signed one stays valid until this one is signed.
        live.stream().filter(a -> a.getStatus() == Status.PENDING_SIGNATURE).forEach(a -> {
            a.setStatus(Status.SUPERSEDED);
            a.setSupersededAt(OffsetDateTime.now());
            repo.save(a);
        });
        String ref = newReference(type);
        String html = template.render(type, ref, d, LocalDate.now(ZoneId.of("Asia/Kolkata")));
        PartnerAgreement a = repo.save(PartnerAgreement.builder()
                .userId(userId).partnerType(type).templateVersion(PartnerAgreementTemplate.VERSION)
                .status(Status.PENDING_SIGNATURE).referenceNo(ref)
                .partnerName(d.partnerName().trim()).businessName(d.businessName()).sourceRef(sourceRef)
                .contentHtml(html).contentSha256(sha256(html))
                .build());
        log.info("Partner agreement {} ({} {}) created for user {}", ref, type, PartnerAgreementTemplate.VERSION, userId);
        return a;
    }

    public List<PartnerAgreement> mine(UUID userId) {
        return repo.findByUserIdOrderByCreatedAtDesc(userId);
    }

    public PartnerAgreement mine(UUID userId, UUID id) {
        PartnerAgreement a = repo.findById(id).orElseThrow(() -> new NoSuchElementException("Agreement not found"));
        if (!a.getUserId().equals(userId)) throw new NoSuchElementException("Agreement not found");
        return a;
    }

    /**
     * Electronic acceptance: the partner types their full name (must match the name on
     * the agreement) and ticks the consent box. Stored with time, IP, browser and the
     * text's SHA-256, which is re-checked so a changed text can never be signed.
     */
    @Transactional
    public PartnerAgreement sign(UUID userId, UUID id, String typedName, boolean accepted, String ip, String userAgent) {
        PartnerAgreement a = mine(userId, id);
        if (a.getStatus() == Status.SIGNED) return a;
        if (a.getStatus() != Status.PENDING_SIGNATURE) {
            throw new IllegalStateException("This version of the agreement has been replaced. Please sign the latest one.");
        }
        if (!accepted) throw new IllegalArgumentException("Please tick the box to confirm you accept the agreement");
        if (typedName == null || !typedName.trim().matches("[\\p{L} .'-]{2,120}")
                || !NameMatcher.matches(typedName, a.getPartnerName())) {
            throw new IllegalArgumentException("Type your full name as it appears on the agreement: " + a.getPartnerName());
        }
        if (!sha256(a.getContentHtml()).equals(a.getContentSha256())) {
            log.error("Partner agreement {} text does not match its fingerprint; refusing to sign", a.getReferenceNo());
            throw new IllegalStateException("This agreement could not be signed. Please contact support.");
        }
        a.setStatus(Status.SIGNED);
        a.setSignedAt(OffsetDateTime.now());
        a.setSignedName(typedName.trim());
        a.setSignedIp(cut(ip, 64));
        a.setSignedUserAgent(cut(userAgent, 300));
        a.setSignMethod("CLICKWRAP");
        // A signed older version is now replaced by this one.
        repo.findByUserIdAndPartnerTypeAndStatusIn(userId, a.getPartnerType(), List.of(Status.SIGNED)).stream()
                .filter(o -> !o.getId().equals(a.getId()))
                .forEach(o -> { o.setStatus(Status.SUPERSEDED); o.setSupersededAt(OffsetDateTime.now()); repo.save(o); });
        log.info("Partner agreement {} signed by user {}", a.getReferenceNo(), userId);
        return repo.save(a);
    }

    public PartnerAgreement byId(UUID id) {
        return repo.findById(id).orElseThrow(() -> new NoSuchElementException("Agreement not found"));
    }

    public List<PartnerAgreement> adminList(UUID userId, String status) {
        if (userId != null) return repo.findByUserIdOrderByCreatedAtDesc(userId);
        if (status != null && !status.isBlank()) return repo.findTop500ByStatusOrderByCreatedAtDesc(Status.valueOf(status));
        return repo.findTop500ByOrderByCreatedAtDesc();
    }

    static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String newReference(PartnerType type) {
        StringBuilder b = new StringBuilder("PA-").append(type.name().charAt(0)).append('-');
        for (int i = 0; i < 8; i++) b.append(REF_CHARS.charAt(RANDOM.nextInt(REF_CHARS.length())));
        return b.toString();
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}
