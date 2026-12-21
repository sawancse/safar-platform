package com.safar.user.agreement;

import com.safar.user.agreement.PartnerAgreement.PartnerType;
import com.safar.user.agreement.PartnerAgreement.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PartnerAgreementServiceTest {

    private final PartnerAgreementRepository repo = mock(PartnerAgreementRepository.class);
    private final List<PartnerAgreement> store = new ArrayList<>();
    private final PartnerAgreementService service = new PartnerAgreementService(repo,
            new PartnerAgreementTemplate("Test Co Pvt Ltd", "1 MG Road, Bengaluru", "Bengaluru"));
    private final UUID user = UUID.randomUUID();

    private static PartnerAgreementTemplate.Details details(String name) {
        return new PartnerAgreementTemplate.Details(name, "Ramesh Drivers", "XXXXXX234F", "Indiranagar, Bengaluru",
                "9999999999", "r@example.com", "Driver hire");
    }

    @BeforeEach
    void setUp() {
        when(repo.save(any())).thenAnswer(i -> {
            PartnerAgreement a = i.getArgument(0);
            if (a.getId() == null) { a.setId(UUID.randomUUID()); store.add(a); }
            return a;
        });
        when(repo.findById(any())).thenAnswer(i -> store.stream().filter(a -> a.getId().equals(i.getArgument(0))).findFirst());
        when(repo.findByUserIdAndPartnerTypeAndStatusIn(any(), any(), any())).thenAnswer(i -> store.stream()
                .filter(a -> a.getUserId().equals(i.getArgument(0)) && a.getPartnerType() == i.getArgument(1)
                        && ((List<?>) i.getArgument(2)).contains(a.getStatus())).toList());
    }

    @Test
    void createsAFilledInAgreementOnceAndReusesIt() {
        PartnerAgreement a = service.ensure(user, PartnerType.DRIVER, details("Ramesh Yadav"), "listing-1");
        assertThat(a.getStatus()).isEqualTo(Status.PENDING_SIGNATURE);
        assertThat(a.getReferenceNo()).startsWith("PA-D-");
        assertThat(a.getContentHtml()).contains("Driver Partner Agreement", "Ramesh Yadav", "XXXXXX234F",
                "Test Co Pvt Ltd", "courts at Bengaluru", "driving licence");
        assertThat(a.getContentSha256()).hasSize(64);
        assertThat(service.ensure(user, PartnerType.DRIVER, details("Ramesh Yadav"), "listing-2").getId()).isEqualTo(a.getId());
        assertThat(store).hasSize(1);
    }

    @Test
    void partnerDetailsAreHtmlEscaped() {
        PartnerAgreement a = service.ensure(user, PartnerType.VENDOR, details("<script>x</script> Kumar"), null);
        assertThat(a.getContentHtml()).doesNotContain("<script>").contains("&lt;script&gt;");
    }

    @Test
    void signingNeedsTheNameAndConsentAndIsRecorded() {
        PartnerAgreement a = service.ensure(user, PartnerType.HOST, details("Ramesh Kumar Yadav"), null);
        assertThatThrownBy(() -> service.sign(user, a.getId(), "Ramesh Yadav", false, "1.2.3.4", "UA"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("tick");
        assertThatThrownBy(() -> service.sign(user, a.getId(), "Suresh", true, "1.2.3.4", "UA"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("full name");
        PartnerAgreement s = service.sign(user, a.getId(), "Ramesh Yadav", true, "1.2.3.4", "Mozilla");
        assertThat(s.getStatus()).isEqualTo(Status.SIGNED);
        assertThat(s.getSignedAt()).isNotNull();
        assertThat(s.getSignedIp()).isEqualTo("1.2.3.4");
        assertThat(s.getSignMethod()).isEqualTo("CLICKWRAP");
    }

    @Test
    void someoneElseCannotSeeOrSignIt() {
        PartnerAgreement a = service.ensure(user, PartnerType.HOST, details("Ramesh Yadav"), null);
        assertThatThrownBy(() -> service.sign(UUID.randomUUID(), a.getId(), "Ramesh Yadav", true, null, null))
                .isInstanceOf(java.util.NoSuchElementException.class);
    }

    @Test
    void aTamperedTextCannotBeSigned() {
        PartnerAgreement a = service.ensure(user, PartnerType.HOST, details("Ramesh Yadav"), null);
        a.setContentHtml(a.getContentHtml().replace("15 days", "1 day"));
        assertThatThrownBy(() -> service.sign(user, a.getId(), "Ramesh Yadav", true, null, null))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aNewTemplateVersionReplacesAnUnsignedOldOne() {
        PartnerAgreement old = service.ensure(user, PartnerType.HOST, details("Ramesh Yadav"), null);
        old.setTemplateVersion("2020-01-v0");
        PartnerAgreement fresh = service.ensure(user, PartnerType.HOST, details("Ramesh Yadav"), null);
        assertThat(fresh.getId()).isNotEqualTo(old.getId());
        assertThat(old.getStatus()).isEqualTo(Status.SUPERSEDED);
    }

    @Test
    void hostVendorAndDriverGetTheirOwnTerms() {
        var t = new PartnerAgreementTemplate("Co", "", "");
        assertThat(t.render(PartnerType.HOST, "R", details("A B"), java.time.LocalDate.now())).contains("Form C");
        assertThat(t.render(PartnerType.VENDOR, "R", details("A B"), java.time.LocalDate.now())).contains("FSSAI");
        assertThat(t.render(PartnerType.DRIVER, "R", details("A B"), java.time.LocalDate.now()))
                .contains("police verification").contains("registered office");
    }
}
