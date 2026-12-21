package com.safar.user.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

public record HostKycDto(
        UUID id,
        UUID userId,
        String status,
        // Contact (from user profile, surfaced for admin)
        String hostName,
        String hostPhone,
        String hostEmail,
        // Identity
        String fullLegalName,
        LocalDate dateOfBirth,
        String aadhaarNumber,
        Boolean aadhaarVerified,
        String panNumber,
        Boolean panVerified,
        // Document URLs
        String aadhaarFrontUrl,
        String aadhaarBackUrl,
        String panUrl,
        String selfieUrl,
        String faceVideoUrl,
        String faceVideoCode,
        String faceVideoStatus,
        OffsetDateTime faceVideoReviewedAt,
        String faceVideoRejectReason,
        // Address
        String addressLine1,
        String addressLine2,
        String city,
        String state,
        String pincode,
        // Bank
        String bankAccountName,
        String bankAccountNumber,
        String bankIfsc,
        String bankName,
        Boolean bankVerified,
        // Business
        String gstin,
        Boolean gstVerified,
        String businessName,
        String businessType,
        // Meta
        OffsetDateTime submittedAt,
        OffsetDateTime verifiedAt,
        OffsetDateTime rejectedAt,
        String rejectionReason,
        int completionPercent,
        // Automatic checks: provider null = old flow (marked verified without any check)
        String verificationProvider,
        boolean aadhaarOtpPending,
        String panNameOnRecord,
        String aadhaarNameOnRecord,
        String bankNameOnRecord,
        String gstNameOnRecord,
        Double faceMatchScore,
        String checkNotes
) {}
