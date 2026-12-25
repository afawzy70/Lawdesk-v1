package com.lawdesk.changes;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.deadlines.BusinessDays;
import com.lawdesk.notifications.NotificationPublisher;
import com.lawdesk.notifications.NotificationTypes;

/**
 * LD-073: reminds the system administrators of a request that has waited more than three working days (Friday, Saturday and
 * the approved official holidays do not count). At most one reminder per request and administrator for each working day.
 */
@Component
public class ChangeRequestReminders {

    static final int LATE_AFTER_WORKING_DAYS = 3;
    private static final ZoneId ZONE = ZoneId.of("Asia/Kuwait");
    private static final Logger log = LoggerFactory.getLogger(ChangeRequestReminders.class);

    private final JdbcClient jdbc;
    private final ChangeRequestStore store;
    private final BusinessDays days;
    private final NotificationPublisher notifications;

    ChangeRequestReminders(JdbcClient jdbc, ChangeRequestStore store, BusinessDays days, NotificationPublisher notifications) {
        this.jdbc = jdbc;
        this.store = store;
        this.days = days;
        this.notifications = notifications;
    }

    @Scheduled(initialDelayString = "PT8M", fixedDelayString = "PT1H")
    void tick() {
        try {
            int raised = raise(LocalDate.now(ZONE));
            if (raised > 0) {
                log.info("change request reminders: {} notifications", raised);
            }
        } catch (RuntimeException e) {
            log.error("change request reminders failed", e);
        }
    }

    /** @return the number of notifications newly stored on {@code today} */
    @Transactional
    public int raise(LocalDate today) {
        Set<LocalDate> holidays = days.approvedHolidays();
        if (!BusinessDays.open(today, holidays)) {
            return 0;
        }
        List<UUID> administrators = store.administrators();
        int raised = 0;
        record Waiting(UUID id, long number, UUID caseId, String reference, LocalDate since) {
        }
        List<Waiting> waiting = jdbc.sql("""
                select r.id, r.number, r.case_id, c.reference_no, (r.requested_at at time zone 'Asia/Kuwait')::date as since
                from change_request r join legal_case c on c.id = r.case_id where r.status = 'PENDING' order by r.number""")
                .query((rs, n) -> new Waiting(rs.getObject("id", UUID.class), rs.getLong("number"), rs.getObject("case_id", UUID.class),
                        rs.getString("reference_no"), rs.getObject("since", LocalDate.class))).list();
        for (Waiting w : waiting) {
            if (BusinessDays.between(w.since(), today, holidays) <= LATE_AFTER_WORKING_DAYS) {
                continue;
            }
            boolean any = false;
            for (UUID administrator : administrators) {
                if (notifications.publish(administrator, NotificationTypes.CHANGE_REQUEST_LATE, w.caseId(), "CHANGE:" + w.id(),
                        Map.of("number", String.valueOf(w.number()), "caseReferenceNo", w.reference()), today.toString())) {
                    raised++;
                    any = true;
                }
            }
            if (any) {
                store.event(w.id(), "REMINDED", null, today.toString());
            }
        }
        return raised;
    }
}
