package com.safar.services.service;

import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.VendorKycDocument;
import com.safar.services.entity.enums.KycDocumentType;
import com.safar.services.repository.VendorKycDocumentRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Asks user-service to prepare the vendor's (or driver's) partner agreement when a
 * listing is submitted. Fail-soft: a failure is logged and never blocks the submit;
 * the call is idempotent, so the next submit creates it.
 */
@Component
@Slf4j
public class PartnerAgreementClient {

    private final RestTemplate http;
    private final String url;
    private final UserClient users;
    private final VendorKycDocumentRepository docs;

    public PartnerAgreementClient(@Value("${services.user-service.url}") String userServiceUrl,
                                  UserClient users, VendorKycDocumentRepository docs) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(3_000);
        f.setReadTimeout(15_000);
        this.http = new RestTemplate(f);
        this.url = userServiceUrl + "/api/v1/internal/partner-agreements";
        this.users = users;
        this.docs = docs;
    }

    public void ensureFor(ServiceListing listing) {
        try {
            UserClient.UserInfo u = users.getUser(listing.getVendorUserId());
            String name = u != null && u.name() != null && !u.name().isBlank() ? u.name() : listing.getBusinessName();
            String pan = docs.findByServiceListingIdAndDocumentType(listing.getId(), KycDocumentType.PAN).stream()
                    .map(VendorKycDocument::getDocumentNumber).filter(n -> n != null && n.trim().length() == 10)
                    .map(n -> "XXXXXX" + n.trim().toUpperCase(Locale.ROOT).substring(6)).findFirst().orElse(null);
            Map<String, Object> body = new HashMap<>();
            body.put("userId", listing.getVendorUserId());
            body.put("partnerType", partnerType(listing.getServiceType()));
            body.put("partnerName", name);
            body.put("businessName", listing.getBusinessName());
            body.put("serviceLabel", label(listing.getServiceType()));
            body.put("panMasked", pan);
            body.put("phone", u != null && u.hasPhone() ? u.phone() : null);
            body.put("email", u != null && u.hasEmail() ? u.email() : null);
            body.put("sourceRef", listing.getId().toString());
            http.postForObject(url, body, Map.class);
            log.info("Partner agreement requested for vendor {} (listing {})", listing.getVendorUserId(), listing.getId());
        } catch (Exception e) {
            log.warn("Couldn't prepare partner agreement for listing {}: {}", listing.getId(), e.toString());
        }
    }

    static String partnerType(String serviceType) {
        return "DRIVER_HIRE".equals(serviceType) ? "DRIVER" : "VENDOR";
    }

    static String label(String serviceType) {
        if (serviceType == null) return null;
        String s = serviceType.replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
