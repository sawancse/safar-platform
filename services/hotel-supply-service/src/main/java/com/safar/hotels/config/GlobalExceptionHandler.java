package com.safar.hotels.config;

import com.safar.hotels.supplier.HotelSupplierException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.NoSuchElementException;
import java.util.stream.Collectors;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        String details = ex.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .collect(Collectors.joining("; "));
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, details);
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

    @ExceptionHandler(org.springframework.orm.ObjectOptimisticLockingFailureException.class)
    public ProblemDetail handleConcurrent(Exception ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "This booking was just updated by another request. Please refresh.");
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ProblemDetail handleForbidden(AccessDeniedException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, ex.getMessage());
    }

    @ExceptionHandler(HotelsDisabledException.class)
    public ProblemDetail handleDisabled(HotelsDisabledException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
    }

    /**
     * Never 502/504: Cloudflare (our tunnel) swaps those for its own plain-text page without CORS headers, so the
     * browser only sees "Failed to fetch". The supplier's technical text stays in the log, not in the reply.
     */
    @ExceptionHandler(HotelSupplierException.class)
    public ProblemDetail handleSupplier(HotelSupplierException ex) {
        log.warn("Supplier error: {}", ex.getMessage());
        ProblemDetail pd = supplierProblem(ex);
        if (ex.getSupplierCode() != null) pd.setProperty("supplierCode", ex.getSupplierCode());
        return pd;
    }

    static ProblemDetail supplierProblem(HotelSupplierException ex) {
        Integer status = ex.getHttpStatus();
        if ((status != null && status == 409) || "2001".equals(ex.getSupplierCode())) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    "This room has just sold out or its price changed. Please pick another room.");
        }
        if (status != null && ex.isDefinite()) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY,
                    "The hotel could not accept this request. Please pick another room or try again.");
        }
        return ProblemDetail.forStatusAndDetail(HttpStatus.FAILED_DEPENDENCY,
                "The hotel booking system is not responding right now. Please try again in a few minutes.");
    }
}
