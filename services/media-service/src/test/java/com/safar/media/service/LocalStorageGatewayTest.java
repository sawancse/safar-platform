package com.safar.media.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;

import static org.assertj.core.api.Assertions.*;

class LocalStorageGatewayTest {

    @TempDir Path dir;
    LocalStorageGateway gw;

    @BeforeEach
    void setUp() {
        gw = new LocalStorageGateway(dir.toString(), "http://localhost:8080/", "test-secret");
    }

    @Test
    void uploadThenDownload_roundTripsBytesAndContentType() {
        gw.upload("avatars/u1/a.png", "hello".getBytes(StandardCharsets.UTF_8), "image/png");

        assertThat(gw.exists("avatars/u1/a.png")).isTrue();
        assertThat(new String(gw.download("avatars/u1/a.png"), StandardCharsets.UTF_8)).isEqualTo("hello");
        assertThat(gw.contentType("avatars/u1/a.png")).isEqualTo("image/png");
    }

    @Test
    void publicUrl_pointsAtFilesEndpoint() {
        assertThat(gw.publicUrl("chat/u1/my file.pdf"))
                .isEqualTo("http://localhost:8080/api/v1/media/files/chat/u1/my%20file.pdf");
    }

    @Test
    void presignedUrl_signatureVerifies_andTamperingFails() {
        String url = gw.generatePresignedUrl("kyc/u1/PAN-1.jpg", "image/jpeg");
        assertThat(url).startsWith("http://localhost:8080/api/v1/media/local-upload/kyc/u1/PAN-1.jpg?exp=");

        long exp = Long.parseLong(url.replaceAll(".*exp=(\\d+).*", "$1"));
        String sig = url.replaceAll(".*sig=([0-9a-f]+).*", "$1");

        assertThat(gw.verify("kyc/u1/PAN-1.jpg", exp, sig)).isTrue();
        assertThat(gw.verify("kyc/u2/PAN-1.jpg", exp, sig)).isFalse();
        assertThat(gw.verify("kyc/u1/PAN-1.jpg", exp + 1, sig)).isFalse();
    }

    @Test
    void expiredSignature_isRejected() {
        long past = Instant.now().getEpochSecond() - 10;
        assertThat(gw.verify("a/b.jpg", past, "anything")).isFalse();
    }

    @Test
    void pathTraversal_isRejected() {
        assertThatThrownBy(() -> gw.upload("../../etc/passwd", new byte[]{1}, "text/plain"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> gw.download("/abs/path"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> gw.resolve("a\\..\\..\\b"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
