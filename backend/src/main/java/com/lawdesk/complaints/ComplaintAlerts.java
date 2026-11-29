package com.lawdesk.complaints;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.audit.AuditLog;
import com.lawdesk.notifications.NotificationPublisher;
import com.lawdesk.security.ActorRef;
import com.lawdesk.security.CurrentActor;

/**
 * The in-app alerts of complaints (LD-065), to the responsible researcher while that person is still an active member of the
 * legal department. They carry the complaint's internal number only. A repeated run raises nothing twice. Each alert is off
 * until its period is set; nothing changes a complaint's status.
 */
@Service
class ComplaintAlerts {

    static final String SESSION = "COMPLAINT_SESSION_UPCOMING";
    static final String UNANSWERED = "COMPLAINT_REQUEST_UNANSWERED";
    static final String INACTIVE = "COMPLAINT_INACTIVE";

    private static final ZoneId ZONE = ZoneId.of("Asia/Kuwait");

    private static final String NUMBER = "'CMP-' || extract(year from c.submitted_on)::int || '-' || lpad(c.number_seq::text, 5, '0')";

    /** The researcher, only while enabled and a member of the legal department. */
    private static final String RECIPIENT = " " + """
             and exists (select 1 from app_user u join user_role ur on ur.user_id = u.id join app_role r on r.id = ur.role_id
                         where u.id = c.researcher_id and u.enabled and r.code in ('LEGAL_MANAGER', 'LEGAL_STAFF'))""";

    record Settings(@Min(1) @Max(365) Integer sessionDaysBefore, @Min(1) @Max(365) Integer unansweredAfterDays,
            @Min(1) @Max(3650) Integer inactivityAfterDays) {
    }

    record RunResult(int sessions, int unanswered, int inactive) {
    }

    private record Due(UUID complaint, UUID researcher, UUID record, LocalDate date, String number) {
    }

    private final JdbcClient jdbc;
    private final NotificationPublisher notifications;
    private final CurrentActor currentActor;
    private final AuditLog audit;

    ComplaintAlerts(JdbcClient jdbc, NotificationPublisher notifications, CurrentActor currentActor, AuditLog audit) {
        this.jdbc = jdbc;
        this.notifications = notifications;
        this.currentActor = currentActor;
        this.audit = audit;
    }

    /** Program document: the periods are set by administration; here the administrator or the legal affairs manager. */
    ActorRef requireAdministration() {
        ActorRef actor = currentActor.require();
        boolean allowed = jdbc.sql("""
                        select exists (select 1 from user_role ur join app_role r on r.id = ur.role_id
                                       where ur.user_id = :user and r.code in ('ADMIN', 'LEGAL_MANAGER'))""")
                .param("user", actor.id()).query(Boolean.class).single();
        if (!allowed) {
            throw new AccessDeniedException("the alert periods are set by the administrator or the legal affairs manager");
        }
        return actor;
    }

    @Transactional(readOnly = true)
    Settings settings() {
        return jdbc.sql("select session_days_before, unanswered_after_days, inactivity_after_days from complaint_alert_setting")
                .query((rs, n) -> new Settings(rs.getObject(1, Integer.class), rs.getObject(2, Integer.class), rs.getObject(3, Integer.class)))
                .optional().orElse(new Settings(null, null, null));
    }

    @Transactional
    Settings save(Settings input) {
        ActorRef actor = requireAdministration();
        Settings before = settings();
        jdbc.sql("""
                        insert into complaint_alert_setting (session_days_before, unanswered_after_days, inactivity_after_days, updated_by)
                        values (:session, :unanswered, :inactivity, :actor)
                        on conflict (id) do update set session_days_before = :session, unanswered_after_days = :unanswered,
                               inactivity_after_days = :inactivity, updated_at = now(), updated_by = :actor""")
                .param("session", input.sessionDaysBefore()).param("unanswered", input.unansweredAfterDays())
                .param("inactivity", input.inactivityAfterDays()).param("actor", actor.id()).update();
        audit.recordWithChange("COMPLAINT_ALERT_SETTINGS", actor.id(), actor.username(), "COMPLAINT_ALERT_SETTING", "settings",
                text(before) + " -> " + text(input));
        return input;
    }

    private static String text(Settings s) {
        return s.sessionDaysBefore() + "/" + s.unansweredAfterDays() + "/" + s.inactivityAfterDays();
    }

    @Transactional
    RunResult run() {
        Settings settings = settings();
        LocalDate today = LocalDate.now(ZONE);
        return new RunResult(sessions(settings.sessionDaysBefore(), today), unanswered(settings.unansweredAfterDays(), today),
                inactive(settings.inactivityAfterDays(), today));
    }

    private int sessions(Integer days, LocalDate today) {
        if (days == null) {
            return 0;
        }
        return publish(SESSION, due("select c.id, c.researcher_id, s.id as record, s.next_on as d, " + NUMBER + " as number"
                + " from complaint c join complaint_session s on s.complaint_id = c.id"
                + " where c.status = 'UNDER_INVESTIGATION' and s.next_on between :from and :to" + RECIPIENT, today,
                today.plusDays(days)));
    }

    private int unanswered(Integer days, LocalDate today) {
        if (days == null) {
            return 0;
        }
        return publish(UNANSWERED, due("select c.id, c.researcher_id, q.id as record, q.requested_on as d, " + NUMBER + " as number"
                + " from complaint c join complaint_request q on q.complaint_id = c.id"
                + " where c.status = 'UNDER_INVESTIGATION' and q.responded_on is null and q.requested_on <= :to"
                + " and cast(:from as date) is not null" + RECIPIENT, today, today.minusDays(days)));
    }

    /** Recorded activity: a session, a request, a document or a status change (design D-23, to be confirmed). */
    private int inactive(Integer days, LocalDate today) {
        if (days == null) {
            return 0;
        }
        String last = """
                (select max(x.at) from (
                    select created_at as at from complaint_session where complaint_id = c.id
                    union all select created_at from complaint_request where complaint_id = c.id
                    union all select created_at from complaint_document where complaint_id = c.id
                    union all select changed_at from complaint_status_history where complaint_id = c.id) x)""";
        return publish(INACTIVE, due("select c.id, c.researcher_id, c.id as record, (" + last + " at time zone 'Asia/Kuwait')::date as d, "
                + NUMBER + " as number from complaint c where c.status = 'UNDER_INVESTIGATION' and (" + last
                + " at time zone 'Asia/Kuwait')::date <= :to and cast(:from as date) is not null" + RECIPIENT, today, today.minusDays(days)));
    }

    private java.util.List<Due> due(String sql, LocalDate from, LocalDate to) {
        return jdbc.sql(sql).param("from", from).param("to", to)
                .query((rs, n) -> new Due(rs.getObject("id", UUID.class), rs.getObject("researcher_id", UUID.class),
                        rs.getObject("record", UUID.class), rs.getObject("d", LocalDate.class), rs.getString("number")))
                .list();
    }

    private int publish(String type, java.util.List<Due> due) {
        int raised = 0;
        for (Due d : due) {
            if (notifications.publish(d.researcher(), type, null, "COMPLAINT:" + d.complaint(),
                    Map.of("complaintNumber", d.number(), "date", d.date().toString()), d.record() + ":" + d.date())) {
                raised++;
            }
        }
        return raised;
    }
}
