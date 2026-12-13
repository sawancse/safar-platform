package com.safar.payment.entity.enums;

public enum RefundType {
    FULL_CANCELLATION,
    PARTIAL_CANCELLATION,
    DISPUTE,
    MEDICAL_TREATMENT,
    PRORATED,
    FX_ADJUSTED,
    CHEF_BOOKING,
    DRIVER_SETTLEMENT,      // advance was more than a driver trip's final (odometer) bill
    DEPOSIT_REFUND,         // appliance rental: refundable deposit (less anything the vendor kept) back
    DEPOSIT_ADJUSTMENT      // appliance rental: admin gave back part of what the vendor kept
}
