package com.safar.notification.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SmsSafeTest {
    @Test
    void rupeeSignBecomesRs() {
        assertThat(SmsService.smsSafe("₹1,500")).isEqualTo("Rs 1,500");
        assertThat(SmsService.smsSafe("₹ 1,500")).isEqualTo("Rs 1,500");
        assertThat(SmsService.smsSafe("Wedding x1")).isEqualTo("Wedding x1");
        assertThat(SmsService.smsSafe("2 × Waiter")).isEqualTo("2 x Waiter");
        assertThat(SmsService.smsSafe(null)).isEmpty();
    }
}
