package com.safar.user.verification;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class IdVerificationServiceTest {

    private final IdVerificationCheckRepository repo = mock(IdVerificationCheckRepository.class);
    private final UUID user = UUID.randomUUID();

    private IdVerificationService service(IdVerificationProvider p) {
        return new IdVerificationService(p, repo, 3, null);
    }

    @Test
    void panPassesAndIsLoggedWithoutTheFullNumber() {
        var v = service(new SandboxIdVerificationProvider()).pan(user, "ABCPK1234F", "Rajesh Kumar", null);
        assertThat(v.passed()).isTrue();
        assertThat(v.nameMatches()).isTrue();
        var row = ArgumentCaptor.forClass(IdVerificationCheck.class);
        verify(repo).save(row.capture());
        assertThat(row.getValue().getInputMasked()).isEqualTo("****234F");
        assertThat(row.getValue().getProvider()).isEqualTo("sandbox");
        assertThat(row.getValue().getOutcome()).isEqualTo("VALID");
    }

    @Test
    void panOfSomeoneElseIsAValidRecordWithADifferentName() {
        var v = service(new SandboxIdVerificationProvider()).pan(user, "YYYYY1234F", "Rajesh Kumar", null);
        assertThat(v.result().isValid()).isTrue();
        assertThat(v.nameMatches()).isFalse();
        assertThat(v.passed()).isFalse();
    }

    @Test
    void unknownPanIsRefused() {
        var v = service(new SandboxIdVerificationProvider()).pan(user, "ZZZZZ1234F", "Rajesh Kumar", null);
        assertThat(v.refused()).isTrue();
    }

    @Test
    void aadhaarOtpRoundTrip() {
        var s = service(new SandboxIdVerificationProvider());
        var start = s.startAadhaarOtp(user, "234567890123");
        assertThat(start.result().isValid()).isTrue();
        String ref = start.result().reference();
        assertThat(s.confirmAadhaarOtp(user, ref, "000000", "R K").refused()).isTrue();
        assertThat(s.confirmAadhaarOtp(user, ref, SandboxIdVerificationProvider.OTP, "R K").passed()).isTrue();
        // an OTP can't be used twice
        assertThat(s.confirmAadhaarOtp(user, ref, SandboxIdVerificationProvider.OTP, "R K").refused()).isTrue();
        assertThat(s.startAadhaarOtp(user, "123456789012").refused()).isTrue();
    }

    @Test
    void bankMatchesAnyOfTheGivenNames() {
        var v = service(new SandboxIdVerificationProvider())
                .bank(user, "50100012349999", "HDFC0001234", "Acme Stays", "Rajesh Kumar");
        assertThat(v.nameMatches()).isFalse();  // sandbox: ...9999 is held by someone else
        var ok = service(new SandboxIdVerificationProvider())
                .bank(user, "50100012341234", "HDFC0001234", "Acme Stays", "Rajesh Kumar");
        assertThat(ok.passed()).isTrue();
    }

    @Test
    void licenceExpiredOrUnknownIsRefused() {
        var s = service(new SandboxIdVerificationProvider());
        assertThat(s.drivingLicence(user, "KA0120190009999", LocalDate.of(1990, 1, 1), "R K").refused()).isTrue();
        assertThat(s.drivingLicence(user, "KA0120190000000", LocalDate.of(1990, 1, 1), "R K").refused()).isTrue();
        var ok = s.drivingLicence(user, "KA0120191234567", LocalDate.of(1990, 1, 1), "R K");
        assertThat(ok.passed()).isTrue();
        assertThat(ok.result().validTill()).isNotNull();
    }

    @Test
    void providerFailureIsUnavailableAndStillLogged() {
        IdVerificationProvider broken = mock(IdVerificationProvider.class);
        when(broken.name()).thenReturn("vendorx");
        when(broken.verifyPan(any(), any(), any())).thenThrow(new RuntimeException("timeout"));
        var v = service(broken).pan(user, "ABCPK1234F", "Rajesh Kumar", null);
        assertThat(v.unavailable()).isTrue();
        assertThat(v.passed()).isFalse();
        verify(repo).save(any());
    }

    @Test
    void dailyLimitStopsFurtherChecks() {
        when(repo.countByUserIdAndCheckTypeAndCreatedAtAfter(eq(user), eq("PAN"), any())).thenReturn(3L);
        assertThatThrownBy(() -> service(new SandboxIdVerificationProvider()).pan(user, "ABCPK1234F", "R K", null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Too many");
        verify(repo, never()).save(any());
    }

    @Test
    void noneProviderNeverVerifies() {
        var v = service(new NoIdVerificationProvider()).pan(user, "ABCPK1234F", "Rajesh Kumar", null);
        assertThat(v.unavailable()).isTrue();
        assertThat(IdVerificationService.providerFor("none").name()).isEqualTo("none");
        assertThatThrownBy(() -> IdVerificationService.providerFor("cashfree")).isInstanceOf(IllegalStateException.class);
    }
}
