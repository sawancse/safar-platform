package com.safar.services.config;

import com.safar.services.entity.enums.KycDocumentType;
import com.safar.services.entity.enums.ServiceListingType;
import com.safar.services.service.ServiceListingPublishValidator.MissingKycException;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GlobalExceptionHandlerTest {

    @Test
    void missingKycIsABadRequestWithTheMissingDocuments() {
        ProblemDetail pd = new GlobalExceptionHandler().handleMissingKyc(
                new MissingKycException(ServiceListingType.VENUE, Set.of(KycDocumentType.PAN, KycDocumentType.AADHAAR)));

        assertEquals(400, pd.getStatus());
        assertEquals("Missing KYC documents", pd.getTitle());
        assertEquals("Upload these documents before submitting: Aadhaar, PAN", pd.getDetail());
        assertEquals(List.of("AADHAAR", "PAN"), pd.getProperties().get("missing"));
    }

    @Test
    void everyKycTypeHasALabel() {
        for (KycDocumentType t : KycDocumentType.values()) {
            assertFalse(GlobalExceptionHandler.kycLabel(t).isBlank(), t.name());
        }
    }
}
