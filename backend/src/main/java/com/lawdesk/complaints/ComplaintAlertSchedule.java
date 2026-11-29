package com.lawdesk.complaints;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Runs the complaint alerts hourly; tests switch scheduling off and call the run. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "lawdesk.followup.schedule-enabled", havingValue = "true", matchIfMissing = true)
class ComplaintAlertSchedule {

    private static final Logger log = LoggerFactory.getLogger(ComplaintAlertSchedule.class);

    private final ComplaintAlerts alerts;

    ComplaintAlertSchedule(ComplaintAlerts alerts) {
        this.alerts = alerts;
    }

    @Scheduled(initialDelayString = "PT7M", fixedDelayString = "PT1H")
    void tick() {
        try {
            ComplaintAlerts.RunResult result = alerts.run();
            log.info("complaint alerts: {} sessions, {} unanswered, {} inactive", result.sessions(), result.unanswered(),
                    result.inactive());
        } catch (RuntimeException e) {
            log.error("complaint alerts failed", e);
        }
    }
}
