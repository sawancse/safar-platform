package com.safar.services.service;

import com.safar.services.entity.ServiceListing;
import com.safar.services.repository.ServiceListingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class QrScanServiceTest {

    @Mock JdbcTemplate jdbc;
    @Mock ServiceListingRepository repo;
    QrScanService svc;
    UUID vendor = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        // Unreachable listing-service: stay-listing lookups fail fast and are ignored.
        svc = new QrScanService(jdbc, repo, "http://127.0.0.1:1");
        ServiceListing l = new ServiceListing();
        l.setVendorUserId(vendor);
        l.setVendorSlug("sharma-tent-house");
        when(repo.findByVendorSlug("sharma-tent-house")).thenReturn(Optional.of(l));
        when(repo.findByVendorSlug(argThat(s -> !"sharma-tent-house".equals(s)))).thenReturn(Optional.empty());
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(), any(), any(), any())).thenReturn(0);
    }

    @Test
    void vendorScan_isRecordedAgainstTheVendor() {
        var r = svc.record("s", "sharma-tent-house", "a".repeat(64));
        assertThat(r.recorded()).isTrue();
        verify(jdbc).update(startsWith("INSERT INTO services.qr_scans"), eq("S"), eq("sharma-tent-house"), eq(vendor), eq("a".repeat(64)));
    }

    @Test
    void repeatScanBySameVisitorWithinWindow_isNotCountedTwice() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(), any(), any(), any())).thenReturn(1);
        assertThat(svc.record("S", "sharma-tent-house", "b".repeat(64)).recorded()).isFalse();
        verify(jdbc, never()).update(anyString(), any(), any(), any(), any());
    }

    @Test
    void unknownOrMalformedTargets_areIgnored() {
        assertThat(svc.record("s", "no-such-vendor", null).recorded()).isFalse();
        assertThat(svc.record("x", "sharma-tent-house", null).recorded()).isFalse();
        assertThat(svc.record("s", "../etc/passwd", null).recorded()).isFalse();
        assertThat(svc.record("l", "not-a-uuid", null).recorded()).isFalse();
        assertThat(svc.record("l", UUID.randomUUID().toString(), null).recorded()).isFalse();   // listing-service down
        verify(jdbc, never()).update(anyString(), any(), any(), any(), any());
    }

    @Test
    void badVisitorHash_isDroppedButScanStillCounts() {
        assertThat(svc.record("s", "sharma-tent-house", "<script>").recorded()).isTrue();
        verify(jdbc).update(anyString(), eq("S"), eq("sharma-tent-house"), eq(vendor), isNull());
    }
}
