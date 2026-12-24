package com.safar.messaging.privacy;

import com.safar.messaging.dto.SendMessageRequest;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ChatContactFilterTest {

    private static SendMessageRequest text(String content) {
        return new SendMessageRequest(UUID.randomUUID(), UUID.randomUUID(), null, content, null, null, null, null, null,
                null, null, null);
    }

    @Test
    void beforePayment_theNumberIsRemoved_afterPaymentItStays() {
        SendMessageRequest m = text("Call 9876543210");
        assertThat(new ChatContactFilter((a, b) -> false).clean(UUID.randomUUID(), m).content())
                .isEqualTo("Call " + ContactText.HIDDEN);
        assertThat(new ChatContactFilter((a, b) -> true).clean(UUID.randomUUID(), m)).isSameAs(m);
    }

    @Test
    void ordinaryMessages_askNobody() {
        AtomicInteger asked = new AtomicInteger();
        SendMessageRequest m = text("Is 24 Dec free? Budget 75000-85000");
        assertThat(new ChatContactFilter((a, b) -> { asked.incrementAndGet(); return false; })
                .clean(UUID.randomUUID(), m)).isSameAs(m);
        assertThat(asked).hasValue(0);
    }
}
