package com.safar.user.service;

import com.safar.user.dto.UpdateKycBankRequest;
import com.safar.user.dto.UpdateKycBusinessRequest;
import com.safar.user.dto.UpdateKycIdentityRequest;
import com.safar.user.entity.HostKyc;
import com.safar.user.entity.enums.KycStatus;
import com.safar.user.repository.HostKycRepository;
import com.safar.user.repository.ProfileRepository;
import com.safar.user.verification.IdVerificationCheckRepository;
import com.safar.user.verification.IdVerificationService;
import com.safar.user.verification.SandboxIdVerificationProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Host KYC is only marked verified by a real check (here the sandbox provider), never on save alone. */
class HostKycVerificationTest {

    private final HostKycRepository kycRepo = mock(HostKycRepository.class);
    private final FraudCheckService fraud = mock(FraudCheckService.class);
    private final TrustScoreService trust = mock(TrustScoreService.class);
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final UUID user = UUID.randomUUID();
    private HostKyc kyc;
    private HostKycService service;

    @BeforeEach
    void setUp() {
        kyc = HostKyc.builder().userId(user).build();
        when(kycRepo.findByUserId(user)).thenReturn(Optional.of(kyc));
        when(kycRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        when(fraud.checkForFraud(any(), any(), any(), any()))
                .thenReturn(new FraudCheckService.FraudCheckResult(0, List.of(), false));
        IdVerificationService ids = new IdVerificationService(new SandboxIdVerificationProvider(),
                mock(IdVerificationCheckRepository.class), 10, null);
        service = new HostKycService(kycRepo, fraud, trust, profiles, ids,
                mock(com.safar.user.agreement.PartnerAgreementService.class));
    }

    private UpdateKycIdentityRequest identity(String name, String pan, String aadhaar) {
        return new UpdateKycIdentityRequest(name, LocalDate.of(1990, 5, 1), aadhaar, pan);
    }

    @Test
    void savingIdentityChecksPanAndSendsAnAadhaarOtpButDoesNotVerifyAadhaar() {
        var dto = service.updateIdentity(user, identity("Rajesh Kumar", "ABCPK1234F", "234567890123"));
        assertThat(dto.panVerified()).isTrue();
        assertThat(dto.aadhaarVerified()).isFalse();
        assertThat(dto.aadhaarOtpPending()).isTrue();
        assertThat(dto.verificationProvider()).isEqualTo("sandbox");
        assertThat(kyc.getStatus()).isEqualTo(KycStatus.ADDRESS_PENDING);
    }

    @Test
    void aadhaarIsVerifiedOnlyWithTheRightOtp() {
        service.updateIdentity(user, identity("Rajesh Kumar", "ABCPK1234F", "234567890123"));
        assertThatThrownBy(() -> service.confirmAadhaarOtp(user, "111111"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Wrong OTP");
        var dto = service.confirmAadhaarOtp(user, SandboxIdVerificationProvider.OTP);
        assertThat(dto.aadhaarVerified()).isTrue();
        assertThat(dto.aadhaarOtpPending()).isFalse();
        assertThat(kyc.getAadhaarVerifiedAt()).isNotNull();
    }

    @Test
    void unknownPanOrSomeoneElsesPanIsRefused() {
        assertThatThrownBy(() -> service.updateIdentity(user, identity("Rajesh Kumar", "ZZZZZ1234F", "234567890123")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("couldn't verify this PAN");
        assertThatThrownBy(() -> service.updateIdentity(user, identity("Rajesh Kumar", "YYYYY1234F", "234567890123")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("doesn't match");
    }

    @Test
    void invalidAadhaarIsRefused() {
        assertThatThrownBy(() -> service.updateIdentity(user, identity("Rajesh Kumar", "ABCPK1234F", "123456789012")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void changingTheAadhaarNumberDropsItsVerification() {
        service.updateIdentity(user, identity("Rajesh Kumar", "ABCPK1234F", "234567890123"));
        service.confirmAadhaarOtp(user, SandboxIdVerificationProvider.OTP);
        kyc.setAadhaarOtpSentAt(OffsetDateTime.now().minusMinutes(5));
        var dto = service.updateIdentity(user, identity("Rajesh Kumar", "ABCPK1234F", "345678901234"));
        assertThat(dto.aadhaarVerified()).isFalse();
        assertThat(dto.aadhaarOtpPending()).isTrue();
    }

    @Test
    void otpCannotBeResentStraightAway() {
        service.updateIdentity(user, identity("Rajesh Kumar", "ABCPK1234F", "234567890123"));
        assertThatThrownBy(() -> service.sendAadhaarOtp(user))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("wait");
        kyc.setAadhaarOtpSentAt(OffsetDateTime.now().minusMinutes(1));
        assertThat(service.sendAadhaarOtp(user).aadhaarOtpPending()).isTrue();
    }

    @Test
    void bankIsVerifiedByTheCheckAndANameMismatchWaitsForOurTeam() {
        kyc.setFullLegalName("Rajesh Kumar");
        var ok = service.updateBank(user, new UpdateKycBankRequest("Rajesh Kumar", "50100012341234", "HDFC0001234", "HDFC"));
        assertThat(ok.bankVerified()).isTrue();

        var other = service.updateBank(user, new UpdateKycBankRequest("Rajesh Kumar", "50100012349999", "HDFC0001234", "HDFC"));
        assertThat(other.bankVerified()).isFalse();
        assertThat(other.checkNotes()).contains("Bank:");

        assertThatThrownBy(() -> service.updateBank(user,
                new UpdateKycBankRequest("Rajesh Kumar", "000000000000", "HDFC0001234", "HDFC")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void gstinIsCheckedAndBadFormatRefused() {
        var dto = service.updateBusiness(user, new UpdateKycBusinessRequest("29ABCDE1234F1Z5", "Acme Stays", "LLP"));
        assertThat(dto.gstVerified()).isTrue();
        assertThatThrownBy(() -> service.updateBusiness(user, new UpdateKycBusinessRequest("29ABCDE", "Acme", "LLP")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(service.updateBusiness(user, new UpdateKycBusinessRequest("", "Acme", "LLP")).gstVerified()).isFalse();
    }

    @Test
    void notesKeepOneLinePerCheck() {
        HostKyc k = new HostKyc();
        HostKycService.note(k, "Bank", "differs");
        HostKycService.note(k, "PAN", "not checked");
        HostKycService.note(k, "Bank", "still differs");
        assertThat(k.getCheckNotes()).isEqualTo("Bank: still differs\nPAN: not checked");
        HostKycService.note(k, "Bank", null);
        HostKycService.note(k, "PAN", null);
        assertThat(k.getCheckNotes()).isNull();
    }
}
