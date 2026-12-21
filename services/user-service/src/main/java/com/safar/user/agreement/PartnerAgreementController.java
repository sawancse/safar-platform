package com.safar.user.agreement;

import com.safar.user.service.HostKycService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Partner agreements: the partner's own (/users/me/agreements), admin (/admin/kyc/partner-agreements), internal. */
@RestController
@RequiredArgsConstructor
public class PartnerAgreementController {

    private final PartnerAgreementService agreements;
    private final PartnerAgreementTemplate template;
    private final HostKycService hostKyc;

    public record Summary(UUID id, String referenceNo, String partnerType, String title, String status,
                          String templateVersion, String partnerName, String businessName, String sourceRef,
                          OffsetDateTime createdAt, OffsetDateTime signedAt, String signedName, String signMethod,
                          String contentSha256, UUID userId) {}

    public record SignRequest(String fullName, Boolean accepted) {}

    /** Body from services-service when a vendor/driver submits a listing. */
    public record CreateRequest(UUID userId, String partnerType, String partnerName, String businessName,
                                String serviceLabel, String panMasked, String address, String phone,
                                String email, String sourceRef) {}

    // ── partner ─────────────────────────────────────────────────────────

    @GetMapping("/api/v1/users/me/agreements")
    public List<Summary> mine(Authentication auth) {
        UUID userId = UUID.fromString(auth.getName());
        hostKyc.ensureHostAgreementIfDue(userId);   // hosts who submitted KYC before agreements existed
        return agreements.mine(userId).stream().map(this::summary).toList();
    }

    @GetMapping("/api/v1/users/me/agreements/{id}")
    public Map<String, Object> one(Authentication auth, @PathVariable UUID id) {
        return withContent(agreements.mine(UUID.fromString(auth.getName()), id));
    }

    @PostMapping("/api/v1/users/me/agreements/{id}/sign")
    public Map<String, Object> sign(Authentication auth, @PathVariable UUID id, @RequestBody SignRequest body,
                                    HttpServletRequest http) {
        PartnerAgreement a = agreements.sign(UUID.fromString(auth.getName()), id, body.fullName(),
                Boolean.TRUE.equals(body.accepted()), clientIp(http), http.getHeader("User-Agent"));
        return withContent(a);
    }

    // ── admin ───────────────────────────────────────────────────────────

    @GetMapping("/api/v1/admin/kyc/partner-agreements")
    public List<Summary> adminList(Authentication auth, @RequestParam(required = false) UUID userId,
                                   @RequestParam(required = false) String status) {
        requireAdmin(auth);
        return agreements.adminList(userId, status).stream().map(this::summary).toList();
    }

    @GetMapping("/api/v1/admin/kyc/partner-agreements/{id}")
    public Map<String, Object> adminOne(Authentication auth, @PathVariable UUID id) {
        requireAdmin(auth);
        PartnerAgreement a = agreements.byId(id);
        Map<String, Object> m = withContent(a);
        m.put("signedIp", a.getSignedIp());
        m.put("signedUserAgent", a.getSignedUserAgent());
        return m;
    }

    // ── internal (not routed by the gateway) ────────────────────────────

    @PostMapping("/api/v1/internal/partner-agreements")
    public Summary create(@RequestBody CreateRequest r) {
        PartnerAgreement.PartnerType type = PartnerAgreement.PartnerType.valueOf(r.partnerType());
        return summary(agreements.ensure(r.userId(), type, new PartnerAgreementTemplate.Details(
                r.partnerName(), r.businessName(), r.panMasked(), r.address(), r.phone(), r.email(), r.serviceLabel()),
                r.sourceRef()));
    }

    private Summary summary(PartnerAgreement a) {
        return new Summary(a.getId(), a.getReferenceNo(), a.getPartnerType().name(), template.title(a.getPartnerType()),
                a.getStatus().name(), a.getTemplateVersion(), a.getPartnerName(), a.getBusinessName(), a.getSourceRef(),
                a.getCreatedAt(), a.getSignedAt(), a.getSignedName(), a.getSignMethod(), a.getContentSha256(), a.getUserId());
    }

    private Map<String, Object> withContent(PartnerAgreement a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("agreement", summary(a));
        m.put("contentHtml", a.getContentHtml());
        return m;
    }

    /** Behind Cloudflare the client address is in CF-Connecting-IP, then X-Forwarded-For. */
    static String clientIp(HttpServletRequest r) {
        String cf = r.getHeader("CF-Connecting-IP");
        if (cf != null && !cf.isBlank()) return cf.trim();
        String xff = r.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) return xff.split(",")[0].trim();
        return r.getRemoteAddr();
    }

    private static void requireAdmin(Authentication auth) {
        boolean admin = auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!admin) throw new AccessDeniedException("Admin access required");
    }
}
