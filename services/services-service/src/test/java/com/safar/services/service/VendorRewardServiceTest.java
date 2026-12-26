package com.safar.services.service;

import com.safar.services.service.VendorRewardService.Job;
import com.safar.services.service.VendorRewardService.Rule;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VendorRewardServiceTest {

    private static final Rule RULE = new Rule(true, OffsetDateTime.now().minusDays(9), null, null, 10_000, 100_000,
            "TENT_HOUSE", 50_000L, 1_000_000L, 3, 500_000);

    private static Job job(UUID vendor, UUID customer, String customerPhone, long commission) {
        return new Job(vendor, UUID.randomUUID(), "SF-1", "PANDIT_PUJA", 100_000, commission, OffsetDateTime.now(),
                customer, customerPhone, "+91 98765 43210");
    }

    private static String hold(Job j, boolean sharedBank, long spent) {
        return VendorRewardService.holdReason(RULE, j, 10_000, sharedBank, spent);
    }

    private static Rule dated(LocalDate from, LocalDate until) {
        return new Rule(true, OffsetDateTime.parse("2027-01-01T10:00:00+05:30"), from, until, 10_000, 100_000,
                "TENT_HOUSE", 50_000L, 1_000_000L, 3, 500_000);
    }

    private static boolean running(Rule r, String at) {
        return VendorRewardService.running(r, OffsetDateTime.parse(at));
    }

    @Test
    void theOfferRunsFromTheFirstToTheLastDayInIndia() {
        Rule r = dated(LocalDate.of(2027, 1, 10), LocalDate.of(2027, 1, 31));
        assertThat(running(r, "2027-01-09T23:59:59+05:30")).isFalse();
        assertThat(running(r, "2027-01-10T00:00:00+05:30")).isTrue();
        assertThat(running(r, "2027-01-31T23:59:59+05:30")).isTrue();
        assertThat(running(r, "2027-02-01T00:00:00+05:30")).isFalse();
        // No dates: from the moment it was switched on, without an end
        assertThat(running(dated(null, null), "2027-01-01T09:59:00+05:30")).isFalse();
        assertThat(running(dated(null, null), "2030-01-01T00:00:00+05:30")).isTrue();
    }

    private static void check(LocalDate from, LocalDate until, long amount, long min) {
        VendorRewardService.check(new VendorRewardService.Settings(from, until, amount, min, 50_000, 1_000_000, 500_000),
                dated(LocalDate.of(2027, 1, 1), null), LocalDate.of(2027, 1, 5));
    }

    @Test
    void refusesDatesAndAmountsThatMakeNoSense() {
        LocalDate past = LocalDate.of(2027, 1, 4), later = LocalDate.of(2027, 1, 20);
        assertThatCode(() -> check(LocalDate.of(2027, 1, 1), later, 10_000, 100_000)).doesNotThrowAnyException();   // start date unchanged
        assertThatThrownBy(() -> check(past, later, 10_000, 100_000)).hasMessageContaining("start date");
        assertThatThrownBy(() -> check(null, past, 10_000, 100_000)).hasMessageContaining("end date");
        assertThatThrownBy(() -> check(later, later.minusDays(1), 10_000, 100_000)).hasMessageContaining("on or after");
        assertThatThrownBy(() -> check(null, null, 500_001, 9_000_000)).hasMessageContaining("₹5,000");
        assertThatThrownBy(() -> check(null, null, 10_000, 9_999)).hasMessageContaining("smallest booking");
    }

    @Test
    void onlyABigTentBookingGetsTheBiggerReward() {
        assertThat(VendorRewardService.amountFor(RULE, "TENT_HOUSE", 1_000_000)).isEqualTo(50_000);
        assertThat(VendorRewardService.amountFor(RULE, "TENT_HOUSE", 999_999)).isEqualTo(10_000);
        assertThat(VendorRewardService.amountFor(RULE, "VENUE", 9_000_000)).isEqualTo(10_000);
    }

    @Test
    void anOrdinaryBookingIsNotHeld() {
        assertThat(hold(job(UUID.randomUUID(), UUID.randomUUID(), "9123456789", 10_000), false, 0)).isNull();
        assertThat(hold(job(UUID.randomUUID(), UUID.randomUUID(), null, 10_000), false, 490_000)).isNull();
    }

    @Test
    void unusualBookingsWaitForAPerson() {
        UUID same = UUID.randomUUID();
        assertThat(hold(job(same, same, "9123456789", 10_000), false, 0)).contains("same account");
        assertThat(hold(job(same, UUID.randomUUID(), "09876543210", 10_000), false, 0)).contains("same phone");
        assertThat(hold(job(same, UUID.randomUUID(), "9123456789", 10_000), true, 0)).contains("bank account");
        assertThat(hold(job(same, UUID.randomUUID(), "9123456789", 9_999), false, 0)).contains("less than the reward");
        assertThat(hold(job(same, UUID.randomUUID(), "9123456789", 10_000), false, 490_001)).contains("limit");
    }
}
