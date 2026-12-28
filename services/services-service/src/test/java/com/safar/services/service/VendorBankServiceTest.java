package com.safar.services.service;

import com.safar.services.entity.VendorBankAccount;
import com.safar.services.repository.VendorBankAccountRepository;
import com.safar.services.security.AES256Encryptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class VendorBankServiceTest {

    @Mock VendorBankAccountRepository repo;
    @InjectMocks VendorBankService service;

    UUID vendor = UUID.randomUUID();
    UUID admin = UUID.randomUUID();

    static VendorBankService.SaveRequest req(String holder, String number, String confirm, String ifsc, String proof) {
        return new VendorBankService.SaveRequest(holder, number, confirm, ifsc, "HDFC Bank", "Gachibowli", proof, null, null);
    }

    static final String PROOF = "https://api.bhramankaro.com/api/v1/media/files/vendor-kyc/x/cheque.jpg";

    @BeforeEach
    void saveReturnsArg() {
        lenient().when(repo.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    void save_newAccount_isPending_withLast4_andNormalisedFields() {
        when(repo.findByVendorUserId(vendor)).thenReturn(Optional.empty());
        VendorBankAccount a = service.save(vendor, req("  Sa Re  Ga Ma Events ", "5010 0123 4567 89", "50100123456789", "hdfc0001234", PROOF));
        assertThat(a.getStatus()).isEqualTo(VendorBankAccount.PENDING);
        assertThat(a.getAccountHolderName()).isEqualTo("Sa Re Ga Ma Events");
        assertThat(a.getAccountNumber()).isEqualTo("50100123456789");
        assertThat(a.getAccountLast4()).isEqualTo("6789");
        assertThat(a.getIfsc()).isEqualTo("HDFC0001234");
        assertThat(VendorBankService.masked(a)).isEqualTo("XXXXXX6789");
    }

    @Test
    void save_rejectsBadInput() {
        lenient().when(repo.findByVendorUserId(vendor)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.save(vendor, req("", "50100123456789", "50100123456789", "HDFC0001234", PROOF)))
                .hasMessageContaining("holder name");
        assertThatThrownBy(() -> service.save(vendor, req("Asha", "1234", "1234", "HDFC0001234", PROOF)))
                .hasMessageContaining("9 to 18 digits");
        assertThatThrownBy(() -> service.save(vendor, req("Asha", "50100123456789", "50100123456788", "HDFC0001234", PROOF)))
                .hasMessageContaining("don't match");
        assertThatThrownBy(() -> service.save(vendor, req("Asha", "50100123456789", "50100123456789", "HDFC1001234", PROOF)))
                .hasMessageContaining("IFSC");
        assertThatThrownBy(() -> service.save(vendor, req("Asha", "50100123456789", "50100123456789", "HDFC0001234", "")))
                .hasMessageContaining("cancelled cheque");
        assertThatThrownBy(() -> service.save(vendor, req("Asha", "50100123456789", "50100123456789", "HDFC0001234", "javascript:alert(1)")))
                .hasMessageContaining("cancelled cheque");
    }

    @Test
    void editingVerifiedAccount_sendsItBackToPending_butSameDetailsKeepVerified() {
        VendorBankAccount existing = VendorBankAccount.builder().vendorUserId(vendor)
                .accountHolderName("Asha Rao").accountNumber("50100123456789").accountLast4("6789")
                .ifsc("HDFC0001234").proofUrl(PROOF).status(VendorBankAccount.VERIFIED).verifiedBy(admin).build();
        when(repo.findByVendorUserId(vendor)).thenReturn(Optional.of(existing));

        // same details (only bank name text) -> stays verified
        assertThat(service.save(vendor, req("Asha Rao", "50100123456789", "50100123456789", "HDFC0001234", PROOF)).getStatus())
                .isEqualTo(VendorBankAccount.VERIFIED);
        // new number -> back to pending, verification cleared
        VendorBankAccount changed = service.save(vendor, req("Asha Rao", "50100999999999", "50100999999999", "HDFC0001234", PROOF));
        assertThat(changed.getStatus()).isEqualTo(VendorBankAccount.PENDING);
        assertThat(changed.getVerifiedBy()).isNull();
    }

    @Test
    void gates_submitNeedsNonRejected_approveNeedsVerified() {
        when(repo.findByVendorUserId(vendor)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.requireSubmittable(vendor)).hasMessageContaining("Add your bank account");
        assertThatThrownBy(() -> service.requireVerified(vendor)).hasMessageContaining("hasn't added payout details");

        VendorBankAccount a = VendorBankAccount.builder().vendorUserId(vendor).status(VendorBankAccount.PENDING).build();
        when(repo.findByVendorUserId(vendor)).thenReturn(Optional.of(a));
        service.requireSubmittable(vendor); // pending is fine to submit
        assertThatThrownBy(() -> service.requireVerified(vendor)).hasMessageContaining("PENDING");

        a.setStatus(VendorBankAccount.REJECTED);
        a.setRejectionReason("Name doesn't match cheque");
        assertThatThrownBy(() -> service.requireSubmittable(vendor)).hasMessageContaining("Name doesn't match cheque");

        a.setStatus(VendorBankAccount.VERIFIED);
        service.requireVerified(vendor);
    }

    static VendorBankService.SaveRequest upi(String id, String proof) {
        return new VendorBankService.SaveRequest("Asha Rao", null, null, null, null, null, proof, "UPI", id);
    }

    @Test
    void upi_isNormalised_masked_andNeedsAScreenshot() {
        when(repo.findByVendorUserId(vendor)).thenReturn(Optional.empty());
        VendorBankAccount a = service.save(vendor, upi(" 9812345678@YBL ", PROOF));
        assertThat(a.getMethod()).isEqualTo("UPI");
        assertThat(a.getUpiId()).isEqualTo("9812345678@ybl");
        assertThat(VendorBankService.masked(a)).isEqualTo("98XXXX@ybl");
        assertThat(a.getStatus()).isEqualTo(VendorBankAccount.PENDING);
        for (String bad : new String[]{null, "", "9812345678", "asha@gmail.com", "a b@ybl", "@ybl"}) {
            assertThatThrownBy(() -> service.save(vendor, upi(bad, PROOF))).hasMessageContaining("valid UPI ID");
        }
        assertThatThrownBy(() -> service.save(vendor, upi("asha@ybl", ""))).hasMessageContaining("screenshot");
    }

    @Test
    void switchingBetweenBankAndUpi_needsVerifyingAgain_andLeavesNothingBehind() {
        VendorBankAccount a = VendorBankAccount.builder().vendorUserId(vendor)
                .accountHolderName("Asha Rao").accountNumber("50100123456789").accountLast4("6789")
                .ifsc("HDFC0001234").bankName("HDFC Bank").proofUrl(PROOF).status(VendorBankAccount.VERIFIED).build();
        when(repo.findByVendorUserId(vendor)).thenReturn(Optional.of(a));
        service.save(vendor, upi("asha@ybl", PROOF));
        assertThat(a.getStatus()).isEqualTo(VendorBankAccount.PENDING);
        assertThat(a.getAccountNumber()).isNull();
        assertThat(a.getIfsc()).isNull();
        assertThat(a.getBankName()).isNull();

        a.setStatus(VendorBankAccount.VERIFIED);
        assertThat(service.save(vendor, upi("ASHA@ybl", PROOF)).getStatus()).isEqualTo(VendorBankAccount.VERIFIED);
        service.save(vendor, req("Asha Rao", "50100123456789", "50100123456789", "HDFC0001234", PROOF));
        assertThat(a.getStatus()).isEqualTo(VendorBankAccount.PENDING);
        assertThat(a.getUpiId()).isNull();
    }

    @Test
    void sameDestination_comparesUpiAndBankSafely() {
        VendorBankAccount upi = VendorBankAccount.builder().method("UPI").upiId("asha@ybl").build();
        VendorBankAccount upi2 = VendorBankAccount.builder().method("UPI").upiId("asha@ybl").build();
        VendorBankAccount bank = VendorBankAccount.builder().accountNumber("50100123456789").ifsc("HDFC0001234").build();
        VendorBankAccount bank2 = VendorBankAccount.builder().accountNumber("50100123456789").ifsc("HDFC0001234").build();
        assertThat(VendorBankService.sameDestination(upi, upi2)).isTrue();
        assertThat(VendorBankService.sameDestination(bank, bank2)).isTrue();
        assertThat(VendorBankService.sameDestination(upi, bank)).isFalse();
        assertThat(VendorBankService.sameDestination(bank, upi)).isFalse();
    }

    @Test
    void verifyAndReject_recordAdmin_rejectNeedsReason() {
        VendorBankAccount a = VendorBankAccount.builder().vendorUserId(vendor).status(VendorBankAccount.PENDING).build();
        when(repo.findByVendorUserId(vendor)).thenReturn(Optional.of(a));

        assertThatThrownBy(() -> service.reject(vendor, admin, " ")).hasMessageContaining("reason");
        assertThat(service.reject(vendor, admin, "Blurry cheque").getStatus()).isEqualTo(VendorBankAccount.REJECTED);
        VendorBankAccount v = service.verify(vendor, admin);
        assertThat(v.getStatus()).isEqualTo(VendorBankAccount.VERIFIED);
        assertThat(v.getVerifiedBy()).isEqualTo(admin);
        assertThat(v.getRejectionReason()).isNull();
    }

    @Test
    void encryptor_roundTrips_randomIv_andFailsLoudlyOnGarbage() {
        AES256Encryptor enc = new AES256Encryptor("t+YZDpLpyNyfaZcSbH9Ak2CMYbJjBKzEdJYZR130CDI=");
        String c1 = enc.encrypt("50100123456789");
        String c2 = enc.encrypt("50100123456789");
        assertThat(c1).isNotEqualTo(c2).doesNotContain("50100123456789");
        assertThat(enc.decrypt(c1)).isEqualTo("50100123456789");
        assertThatThrownBy(() -> enc.decrypt("not-ciphertext")).isInstanceOf(IllegalStateException.class);
    }
}
