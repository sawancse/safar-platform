package com.safar.hotels.supplier;

/** A supplier call failed (network, 4xx/5xx, unexpected body). Maps to 502. */
public class HotelSupplierException extends RuntimeException {

    /** Supplier's own error code when it gave one (e.g. LiteAPI "4005"), else null. */
    private final String supplierCode;

    public HotelSupplierException(String message) {
        this(message, null, null);
    }

    public HotelSupplierException(String message, String supplierCode, Throwable cause) {
        super(message, cause);
        this.supplierCode = supplierCode;
    }

    public String getSupplierCode() {
        return supplierCode;
    }
}
