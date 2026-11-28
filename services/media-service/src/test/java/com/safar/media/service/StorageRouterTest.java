package com.safar.media.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class StorageRouterTest {

    private final LocalStorageGateway local = mock(LocalStorageGateway.class);
    private final S3StorageGateway remote = mock(S3StorageGateway.class);

    @Test
    void headerOverridesDefault_whenAllowed() {
        StorageRouter router = new StorageRouter(local, remote, false, true);
        assertThat(router.useLocal("true")).isTrue();
        assertThat(router.useLocal("TRUE")).isTrue();
        assertThat(router.useLocal("false")).isFalse();
        assertThat(router.useLocal(null)).isFalse();
        assertThat(router.useLocal("garbage")).isFalse();
    }

    @Test
    void headerIgnored_whenOverrideDisabled() {
        StorageRouter router = new StorageRouter(local, remote, false, false);
        assertThat(router.useLocal("true")).isFalse();

        StorageRouter localDefault = new StorageRouter(local, remote, true, false);
        assertThat(localDefault.useLocal("false")).isTrue();
    }

    @Test
    void outsideRequest_usesDefault() {
        assertThat(new StorageRouter(local, remote, true, true).current()).isSameAs(local);
        assertThat(new StorageRouter(local, remote, false, true).current()).isSameAs(remote);
    }
}
