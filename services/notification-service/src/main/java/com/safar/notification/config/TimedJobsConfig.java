package com.safar.notification.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Runs the @Scheduled jobs. The second copy that scripts/mac/switch.sh starts during a deploy
 * sets SAFAR_JOBS_ENABLED=false, so a reminder or refund is never handled by two copies.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "safar.jobs.enabled", havingValue = "true", matchIfMissing = true)
public class TimedJobsConfig {
}
