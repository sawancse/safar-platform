package com.safar.hotels.supplier;

/** A supplier call failed (network, 4xx/5xx, unexpected body). Maps to 502. */
public class HotelSupplierException extends RuntimeException {

    /** Supplier's own error code when it gave one (e.g. LiteAPI "4005"), else null. */
    private final String supplierCode;

    /** HTTP status of the supplier's reply, or null when no reply arrived (timeout, network). */
    private final Integer httpStatus;

    /**
     * True when the supplier clearly said "no" (so nothing was booked or changed).
     * False when the outcome is unknown: timeout, dropped connection, 5xx, 408/429.
     * Money decisions depend on this: never refund on an unknown outcome.
     */
    private final boolean definite;

    public HotelSupplierException(String message) {
        this(message, null, null, null, true);
    }

    public HotelSupplierException(String message, String supplierCode, Throwable cause) {
        this(message, supplierCode, null, cause, false);
    }

    public HotelSupplierException(String message, String supplierCode, Integer httpStatus, Throwable cause, boolean definite) {
        super(message, cause);
        this.supplierCode = supplierCode;
        this.httpStatus = httpStatus;
        this.definite = definite;
    }

    public static boolean isDefiniteHttp(int status) {
        return status >= 400 && status < 500 && status != 408 && status != 429;
    }

    public String getSupplierCode() {
        return supplierCode;
    }

    public Integer getHttpStatus() {
        return httpStatus;
    }

    public boolean isDefinite() {
        return definite;
    }
}
