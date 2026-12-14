package com.safar.user.service;

import com.safar.user.entity.HostKyc;
import com.safar.user.entity.enums.KycStatus;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Host KYC documents can't be swapped while under review or after verification. */
class HostKycDocumentLockTest {

    private static HostKyc kyc(KycStatus status, String videoUrl, String videoStatus) {
        HostKyc k = new HostKyc();
        k.setStatus(status);
        k.setFaceVideoUrl(videoUrl);
        k.setFaceVideoStatus(videoStatus);
        return k;
    }

    @Test
    void beforeSubmitOrAfterRejectionEverythingIsEditable() {
        assertThatCode(() -> HostKycService.checkDocumentsEditable(kyc(KycStatus.NOT_STARTED, "v", "PENDING"), true, true))
                .doesNotThrowAnyException();
        assertThatCode(() -> HostKycService.checkDocumentsEditable(kyc(KycStatus.REJECTED, "v", "APPROVED"), true, true))
                .doesNotThrowAnyException();
    }

    @Test
    void idDocumentsAreLockedOnceSubmittedOrVerified() {
        assertThatThrownBy(() -> HostKycService.checkDocumentsEditable(kyc(KycStatus.SUBMITTED, null, null), true, false))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("being reviewed");
        assertThatThrownBy(() -> HostKycService.checkDocumentsEditable(kyc(KycStatus.VERIFIED, null, null), true, false))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("already verified");
    }

    @Test
    void verifiedHostCanAddAFirstFaceVideoOrRedoARejectedOne() {
        assertThatCode(() -> HostKycService.checkDocumentsEditable(kyc(KycStatus.VERIFIED, null, null), false, true))
                .doesNotThrowAnyException();
        assertThatCode(() -> HostKycService.checkDocumentsEditable(kyc(KycStatus.VERIFIED, "v", "REJECTED"), false, true))
                .doesNotThrowAnyException();
    }

    @Test
    void verifiedHostCannotReplaceAPendingOrApprovedFaceVideo() {
        assertThatThrownBy(() -> HostKycService.checkDocumentsEditable(kyc(KycStatus.VERIFIED, "v", "PENDING"), false, true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("being reviewed");
        assertThatThrownBy(() -> HostKycService.checkDocumentsEditable(kyc(KycStatus.VERIFIED, "v", "APPROVED"), false, true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("already approved");
    }
}
