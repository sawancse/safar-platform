package com.safar.services.dto;

public record MarkVendorPayoutRequest(
        String payoutRef,   // NEFT UTR / Razorpay payout id
        Long payoutPaise,   // optional override; defaults to assignment.payoutPaise
        Long rewardPaise    // wallet balance sent with this payout, as the admin saw it; null = not included
) {}
