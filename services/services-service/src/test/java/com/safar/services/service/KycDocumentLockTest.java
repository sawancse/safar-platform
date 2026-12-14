package com.safar.services.service;

import com.safar.services.entity.VendorKycDocument;
import com.safar.services.entity.enums.KycDocumentType;
import com.safar.services.entity.enums.KycVerificationStatus;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A vendor can't silently swap a KYC document the team has, or is, reviewing. */
class KycDocumentLockTest {

    private static VendorKycDocument doc(KycDocumentType type, KycVerificationStatus status) {
        return VendorKycDocument.builder().documentType(type).verificationStatus(status).build();
    }

    @Test
    void rejectedDocumentCanAlwaysBeReplaced() {
        assertThatCode(() -> KycDocumentService.checkReplaceable(
                doc(KycDocumentType.AADHAAR, KycVerificationStatus.REJECTED), false)).doesNotThrowAnyException();
        assertThatCode(() -> KycDocumentService.checkReplaceable(
                doc(KycDocumentType.FACE_VIDEO, KycVerificationStatus.REJECTED), false)).doesNotThrowAnyException();
    }

    @Test
    void pendingDocumentCanBeReplacedOnlyWhileTheListingIsADraft() {
        assertThatCode(() -> KycDocumentService.checkReplaceable(
                doc(KycDocumentType.PAN, KycVerificationStatus.PENDING), true)).doesNotThrowAnyException();
        assertThatThrownBy(() -> KycDocumentService.checkReplaceable(
                doc(KycDocumentType.PAN, KycVerificationStatus.PENDING), false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("being reviewed");
    }

    @Test
    void verifiedDocumentIsLockedEvenInADraft() {
        assertThatThrownBy(() -> KycDocumentService.checkReplaceable(
                doc(KycDocumentType.FACE_VIDEO, KycVerificationStatus.VERIFIED), true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("face video is already verified");
    }
}
