package com.lawdesk.followup;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.lawdesk.notifications.NotificationPublisher;
import com.lawdesk.notifications.NotificationTypes;

/**
 * LD-070: tells the member of a memo that its due date is near or past, once per due date, while it is not done: a memo or
 * pleading is done when filed, anything else when sent. Nothing is raised until the number of days is set.
 */
@Component
class MemoReminders {

    private final JdbcClient jdbc;
    private final NotificationPublisher notifications;

    MemoReminders(JdbcClient jdbc, NotificationPublisher notifications) {
        this.jdbc = jdbc;
        this.notifications = notifications;
    }

    private record Due(UUID id, UUID caseId, String caseReferenceNo, String title, LocalDate dueOn, UUID member) {
    }

    /** @return the number of notifications newly stored */
    int raise(LocalDate today) {
        Integer days = jdbc.sql("select lead_days from memo_alert_setting")
                .query((rs, n) -> (Integer) rs.getObject("lead_days")).list().stream().filter(java.util.Objects::nonNull)
                .findFirst().orElse(null);
        if (days == null) {
            return 0;
        }
        List<Due> due = jdbc.sql("""
                        select l.id, l.case_id, c.reference_no, l.title, p.due_on,
                               coalesce(l.responsible_member_id, c.primary_member_id) as member
                        from legal_document l
                        join legal_document_plan p on p.legal_document_id = l.id
                        join legal_case c on c.id = l.case_id
                        left join lookup_value v on v.id = l.category_id
                        where p.due_on <= :until and c.status <> 'ARCHIVED'
                          and (l.status in ('DRAFT', 'IN_REVIEW', 'APPROVED')
                               or (l.status = 'SENT'
                                   and v.code in ('STATEMENT_OF_CLAIM', 'DEFENSE_MEMO', 'APPEAL_PLEADING')))
                        order by p.due_on, l.id""")
                .param("until", today.plusDays(days))
                .query((rs, n) -> new Due(rs.getObject("id", UUID.class), rs.getObject("case_id", UUID.class),
                        rs.getString("reference_no"), rs.getString("title"), rs.getObject("due_on", LocalDate.class),
                        rs.getObject("member", UUID.class)))
                .list();
        int raised = 0;
        for (Due memo : due) {
            if (notifications.publish(memo.member(), NotificationTypes.MEMO_DUE, memo.caseId(),
                    "LEGAL_DOCUMENT:" + memo.id(), Map.of("caseReferenceNo", memo.caseReferenceNo(), "title", memo.title(),
                            "dueOn", memo.dueOn().toString()),
                    memo.dueOn().toString())) {
                raised++;
            }
        }
        return raised;
    }
}
