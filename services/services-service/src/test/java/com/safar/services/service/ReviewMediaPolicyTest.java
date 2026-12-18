package com.safar.services.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReviewMediaPolicyTest {

    private final ReviewMediaPolicy policy = new ReviewMediaPolicy("api.bhramankaro.com, localhost,cdn.test");
    private final UUID user = UUID.randomUUID();
    private final String base = "https://api.bhramankaro.com/api/v1/media/files/reviews/" + user + "/";

    @Test
    void acceptsOwnUploadsFromLocalStorageAndCdn() {
        assertThat(policy.photos(user, List.of(base + "1-ab.jpeg", "https://cdn.test/reviews/" + user + "/2.webp")))
                .isEqualTo(base + "1-ab.jpeg,https://cdn.test/reviews/" + user + "/2.webp");
        assertThat(policy.videos(user, List.of("http://localhost:8080/api/v1/media/files/reviews/" + user + "/v.mov")))
                .endsWith("/v.mov");
    }

    @Test
    void nothingAttachedIsNull() {
        assertThat(policy.photos(user, null)).isNull();
        assertThat(policy.videos(user, List.of(" "))).isNull();
        assertThat(ReviewMediaPolicy.split(null)).isEmpty();
    }

    @Test
    void rejectsAnythingThatIsNotTheCustomersOwnUpload() {
        for (String bad : List.of(
                "https://evil.example/api/v1/media/files/reviews/" + user + "/1.jpeg",
                "https://api.bhramankaro.com@evil.example/reviews/" + user + "/1.jpeg",
                "http://api.bhramankaro.com/api/v1/media/files/reviews/" + user + "/1.jpeg",
                "https://api.bhramankaro.com/api/v1/media/files/reviews/" + UUID.randomUUID() + "/1.jpeg",
                "https://api.bhramankaro.com/api/v1/media/files/kyc/" + user + "/1.jpeg",
                "https://api.bhramankaro.com/api/v1/media/files/x/reviews/" + user + "/1.jpeg",
                base + "../../kyc/1.jpeg", base + "1.html", base + "1.mp4", base + "1.jpeg,2.jpeg",
                base + "1.jpeg?x=1", "javascript:alert(1)")) {
            assertThatThrownBy(() -> policy.photos(user, List.of(bad))).as(bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void limitsHowManyCanBeAttached() {
        List<String> eleven = IntStream.range(0, 11).mapToObj(i -> base + i + ".jpeg").toList();
        assertThatThrownBy(() -> policy.photos(user, eleven)).hasMessageContaining("up to 10 photos");
        assertThatThrownBy(() -> policy.videos(user, List.of(base + "1.mp4", base + "2.mp4", base + "3.mp4")))
                .hasMessageContaining("up to 2 videos");
    }
}
