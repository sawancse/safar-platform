package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.dto.PartnerVendorRequest;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.repository.PartnerVendorRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** UPI ID on a vendor added by an admin. */
class PartnerVendorUpiTest {

    private final PartnerVendorRepository repo = mock(PartnerVendorRepository.class);
    private final PartnerVendorService service = new PartnerVendorService(repo);

    private static PartnerVendorRequest req(String json) throws Exception {
        return new ObjectMapper().readValue(json, PartnerVendorRequest.class);
    }

    @Test
    void savesChecksKeepsAndRemovesTheUpiId() throws Exception {
        when(repo.save(any())).thenAnswer(i -> i.getArgument(0));
        String base = "{\"serviceType\":\"PANDIT_PUJA\",\"businessName\":\"A\",\"phone\":\"9812345678\"";
        assertThat(service.create(req(base + "}")).getUpiId()).isNull();
        PartnerVendor v = service.create(req(base + ",\"upiId\":\" Asha@YBL \"}"));
        assertThat(v.getUpiId()).isEqualTo("asha@ybl");
        assertThatThrownBy(() -> service.create(req(base + ",\"upiId\":\"9812345678\"}"))).hasMessageContaining("valid UPI ID");

        UUID id = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(Optional.of(v));
        assertThat(service.update(id, req("{\"notes\":\"x\"}")).getUpiId()).isEqualTo("asha@ybl");
        assertThat(service.update(id, req("{\"upiId\":\"\"}")).getUpiId()).isNull();
    }
}
