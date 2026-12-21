package com.safar.services.service;

import com.safar.services.dto.UploadKycDocumentRequest;
import com.safar.services.entity.enums.KycDocumentType;
import com.safar.services.repository.ServiceListingRepository;
import com.safar.services.repository.VendorKycDocumentRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** PAN and driving licence numbers are checked at upload; only a definite "no" is refused. */
class KycDocumentAutoCheckTest {

    private final IdCheckClient client = mock(IdCheckClient.class);
    private final UserClient users = mock(UserClient.class);
    private final KycDocumentService service = new KycDocumentService(
            mock(VendorKycDocumentRepository.class), mock(ServiceListingRepository.class), client, users);
    private final UUID vendor = UUID.randomUUID();

    private static UploadKycDocumentRequest req(KycDocumentType t, String number, LocalDate dob) {
        return new UploadKycDocumentRequest(t, "https://x/doc.jpg", number, null, dob, null);
    }

    private static IdCheckClient.Result result(String outcome, Boolean nameMatches, String msg) {
        return new IdCheckClient.Result(outcome, "VALID".equals(outcome) && !Boolean.FALSE.equals(nameMatches),
                nameMatches, null, msg, "2031-01-01", "sandbox");
    }

    @Test
    void otherDocumentTypesAreNotChecked() {
        assertThat(service.autoCheck(KycDocumentType.FSSAI, "123", req(KycDocumentType.FSSAI, "123", null), vendor)).isNull();
        verifyNoInteractions(client);
    }

    @Test
    void missingNumberOrBirthDateIsSavedAsNotChecked() {
        assertThat(service.autoCheck(KycDocumentType.PAN, null, req(KycDocumentType.PAN, null, null), vendor).outcome())
                .isEqualTo("SKIPPED");
        assertThat(service.autoCheck(KycDocumentType.DRIVING_LICENSE, "KA0120191234567",
                req(KycDocumentType.DRIVING_LICENSE, "KA0120191234567", null), vendor).outcome()).isEqualTo("SKIPPED");
        verifyNoInteractions(client);
    }

    @Test
    void badFormatsAreRefusedBeforeAnyCheck() {
        assertThatThrownBy(() -> service.autoCheck(KycDocumentType.PAN, "ABC123", req(KycDocumentType.PAN, "ABC123", null), vendor))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("PAN");
        assertThatThrownBy(() -> service.autoCheck(KycDocumentType.DRIVING_LICENSE, "12345",
                req(KycDocumentType.DRIVING_LICENSE, "12345", LocalDate.of(1990, 1, 1)), vendor))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("licence");
        verifyNoInteractions(client);
    }

    @Test
    void licenceIsCheckedWithNumberAndBirthDate() {
        when(users.getUser(vendor)).thenReturn(new UserClient.UserInfo("", "Ramesh Yadav", ""));
        when(client.drivingLicence(eq(vendor), eq("KA0120191234567"), any(), eq("Ramesh Yadav")))
                .thenReturn(result("VALID", null, null));
        var r = service.autoCheck(KycDocumentType.DRIVING_LICENSE, "ka-01 2019 1234567",
                req(KycDocumentType.DRIVING_LICENSE, "ka-01 2019 1234567", LocalDate.of(1990, 1, 1)), vendor);
        assertThat(r.passed()).isTrue();
    }

    @Test
    void expiredOrUnknownLicenceIsRefused() {
        when(client.drivingLicence(any(), any(), any(), any())).thenReturn(result("INVALID", null, "This driving licence has expired"));
        assertThatThrownBy(() -> service.autoCheck(KycDocumentType.DRIVING_LICENSE, "KA0120190009999",
                req(KycDocumentType.DRIVING_LICENSE, "KA0120190009999", LocalDate.of(1990, 1, 1)), vendor))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("expired");
    }

    @Test
    void panWithADifferentNameOrServiceDownIsKeptForOurTeam() {
        when(client.pan(any(), any(), any())).thenReturn(result("VALID", false, null));
        assertThat(service.autoCheck(KycDocumentType.PAN, "abcpk1234f", req(KycDocumentType.PAN, "abcpk1234f", null), vendor)
                .nameMatches()).isFalse();
        when(client.pan(any(), any(), any())).thenReturn(result("UNAVAILABLE", null, "down"));
        assertThat(service.autoCheck(KycDocumentType.PAN, "ABCPK1234F", req(KycDocumentType.PAN, "ABCPK1234F", null), vendor)
                .outcome()).isEqualTo("UNAVAILABLE");
        when(client.pan(any(), any(), any())).thenReturn(result("INVALID", null, "No PAN found with this number"));
        assertThatThrownBy(() -> service.autoCheck(KycDocumentType.PAN, "ZZZZZ1234F", req(KycDocumentType.PAN, "ZZZZZ1234F", null), vendor))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("No PAN found");
    }
}
