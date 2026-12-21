package com.safar.user.verification;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NameMatcherTest {

    @Test
    void sameNameInAnyCaseOrderOrPunctuation() {
        assertThat(NameMatcher.matches("Rajesh Kumar Sharma", "SHARMA RAJESH KUMAR")).isTrue();
        assertThat(NameMatcher.matches("rajesh  kumar.", "Rajesh Kumar")).isTrue();
        assertThat(NameMatcher.matches("Mr. Rajesh Kumar", "RAJESH KUMAR")).isTrue();
    }

    @Test
    void initialsAndAMissingMiddleNameMatch() {
        assertThat(NameMatcher.matches("R Kumar", "Rajesh Kumar")).isTrue();
        assertThat(NameMatcher.matches("Rajesh Sharma", "Rajesh Kumar Sharma")).isTrue();
        assertThat(NameMatcher.matches("Priya", "PRIYA")).isTrue();
    }

    @Test
    void differentPeopleDoNotMatch() {
        assertThat(NameMatcher.matches("Rajesh Kumar", "Suresh Kumar")).isFalse();
        assertThat(NameMatcher.matches("Kumar", "Rajesh Kumar")).isFalse();      // surname only
        assertThat(NameMatcher.matches("R K", "Rajesh Kumar")).isFalse();        // initials only
        assertThat(NameMatcher.matches("Rajesh Kumar", "SANDBOX OTHER PERSON")).isFalse();
        assertThat(NameMatcher.matches(null, "Rajesh")).isFalse();
        assertThat(NameMatcher.matches("Mr", "Rajesh")).isFalse();
    }
}
