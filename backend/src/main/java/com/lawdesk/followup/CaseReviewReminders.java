package com.lawdesk.followup;

import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.lawdesk.cases.CaseReviewers;
import com.lawdesk.notifications.NotificationPublisher;
import com.lawdesk.notifications.NotificationTypes;

/** LD-068: tells the reviewers of a case that has waited longer than the configured period, once per sending. */
@Component
class CaseReviewReminders {

    private final CaseReviewers reviewers;
    private final NotificationPublisher notifications;

    CaseReviewReminders(CaseReviewers reviewers, NotificationPublisher notifications) {
        this.reviewers = reviewers;
        this.notifications = notifications;
    }

    /** @return the number of notifications newly stored; nothing while no period is set */
    int raise() {
        Integer days = reviewers.lateAfterDays();
        if (days == null) {
            return 0;
        }
        int raised = 0;
        for (CaseReviewers.Waiting waiting : reviewers.waitingLongerThan(days)) {
            for (UUID person : reviewers.of(waiting.caseId())) {
                if (notifications.publish(person, NotificationTypes.CASE_REVIEW_LATE, waiting.caseId(),
                        "CASE:" + waiting.caseId(), Map.of("caseReferenceNo", waiting.referenceNo()),
                        waiting.reviewId().toString())) {
                    raised++;
                }
            }
        }
        return raised;
    }
}
