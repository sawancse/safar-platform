package com.safar.services.config;

import com.safar.services.entity.enums.KycDocumentType;
import com.safar.services.service.ServiceListingPublishValidator;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        String details = ex.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .collect(Collectors.joining("; "));
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, details);
    }

    /**
     * Submitting a listing before its required KYC documents are uploaded: a normal validation
     * failure the vendor can fix, not a server error. 400 with the missing document types in
     * {@code missing} (enum names, sorted) and a readable list in {@code detail}.
     */
    @ExceptionHandler(ServiceListingPublishValidator.MissingKycException.class)
    public ProblemDetail handleMissingKyc(ServiceListingPublishValidator.MissingKycException ex) {
        List<KycDocumentType> missing = ex.getMissing().stream()
                .sorted(Comparator.comparing(Enum::name)).toList();
        String names = missing.stream().map(GlobalExceptionHandler::kycLabel).collect(Collectors.joining(", "));
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Upload these documents before submitting: " + names);
        pd.setTitle("Missing KYC documents");
        pd.setProperty("missing", missing.stream().map(Enum::name).toList());
        return pd;
    }

    public static String kycLabel(KycDocumentType t) {
        return switch (t) {
            case AADHAAR -> "Aadhaar";
            case PAN -> "PAN";
            case GST -> "GST certificate";
            case FSSAI -> "FSSAI licence";
            case POLICE_VERIFICATION -> "police verification";
            case LINEAGE_PROOF -> "lineage proof";
            case IPRS -> "IPRS licence";
            case INSURANCE -> "insurance";
            case DRIVING_LICENSE -> "driving licence";
            case FACE_VIDEO -> "face video";
            case OTHER -> "other document";
        };
    }

    @ExceptionHandler(com.safar.services.service.GooglePlacesClient.NotConfiguredException.class)
    public ProblemDetail handlePlacesNotConfigured(RuntimeException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ProblemDetail handleNotFound(NoSuchElementException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleBadRequest(IllegalArgumentException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    public ProblemDetail handleConflict(IllegalStateException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    }
}
