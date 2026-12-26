package com.lawdesk.followup;

import java.util.ArrayList;
import java.util.List;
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
        List<NotificationPublisher.Item> items = new ArrayList<>();
        for (CaseReviewers.Late late : reviewers.lateWithReviewers(days)) {
            items.add(new NotificationPublisher.Item(late.reviewer(), NotificationTypes.CASE_REVIEW_LATE, late.caseId(),
                    "CASE:" + late.caseId(), Map.of("caseReferenceNo", late.referenceNo()), late.reviewId().toString()));
        }
        return notifications.publishAll(items);
    }
}
