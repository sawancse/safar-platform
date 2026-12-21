package com.safar.services.dto;

import com.safar.services.entity.enums.KycDocumentType;

import java.time.LocalDate;

public record UploadKycDocumentRequest(
        KycDocumentType documentType,
        String documentUrl,         // S3 URL, uploaded via media-service first
        String documentNumber,      // FSSAI #, Aadhaar #, etc.
        LocalDate expiresAt,
        LocalDate dateOfBirth,      // driving licence check needs it (Sarathi looks up number + DOB)
        String holderName           // name as on the document; defaults to the vendor's profile name
) {
    public UploadKycDocumentRequest(KycDocumentType documentType, String documentUrl, String documentNumber,
                                    LocalDate expiresAt) {
        this(documentType, documentUrl, documentNumber, expiresAt, null, null);
    }
}
