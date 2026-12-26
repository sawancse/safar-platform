package com.safar.user.scheduler;

import com.safar.user.entity.UserLead;
import com.safar.user.repository.UserLeadRepository;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LeadNurtureSchedulerTest {

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final UserLeadRepository leads = mock(UserLeadRepository.class);
    private final LeadNurtureScheduler scheduler = new LeadNurtureScheduler(leads, kafka);

    private UserLead cold(int count, Integer sentDaysAgo, int activeDaysAgo) {
        OffsetDateTime now = OffsetDateTime.now();
        UserLead lead = UserLead.builder().id(UUID.randomUUID()).email("a@example.com").segment("COLD")
                .lastActiveAt(now.minusDays(activeDaysAgo)).reEngagementCount(count)
                .reEngagementSentAt(sentDaysAgo == null ? null : now.minusDays(sentDaysAgo)).build();
        when(leads.findBySubscribedTrueAndConvertedFalseAndLastActiveAtBefore(any())).thenReturn(List.of(lead));
        return lead;
    }

    private void expectSent(int times) {
        scheduler.sendReEngagement();
        verify(kafka, times(times)).send(eq("lead.nurture.re-engagement"), any(), any());
    }

    @Test
    void sentOnceNotDaily() {
        UserLead lead = cold(0, null, 40);
        scheduler.sendReEngagement();
        expectSent(1);
        assertThat(lead.getReEngagementCount()).isEqualTo(1);
    }

    @Test
    void sentAgainAfterThirtyDays() {
        cold(1, 31, 80);
        expectSent(1);
    }

    @Test
    void stopsAfterThree() {
        cold(3, 60, 200);
        expectSent(0);
    }

    @Test
    void startsAgainWhenTheyCameBackAndLeft() {
        UserLead lead = cold(3, 90, 40);
        expectSent(1);
        assertThat(lead.getReEngagementCount()).isEqualTo(1);
    }
}
