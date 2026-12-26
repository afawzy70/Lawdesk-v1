package com.lawdesk.followup;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.notifications.NotificationPublisher;
import com.lawdesk.tasks.TaskFollowUp;

/**
 * The follow-up run (requirements sections 18.3 and 32, decision D11): marks information requests whose reply is late as
 * overdue, marks open tasks past their due date late, and raises the in-app notifications of what needs attention. It never closes anything, sends nothing outside the
 * system and is safe to repeat: a notification exists once per type, record and user.
 */
@Component
public class FollowUpRun {

    /** What one run did. */
    public record Result(int overdueRequests, int notifications, int lateTasks) {
    }

    /** The advisory lock that keeps two follow-up runs apart. */
    static final long LOCK_KEY = 8_320_083L;

    private static final ZoneId ZONE = ZoneId.of("Asia/Kuwait");

    private final JdbcClient jdbc;
    private final NotificationPublisher notifications;
    private final TaskFollowUp tasks;
    private final DateReminders dates;

    private final CaseReviewReminders reviews;
    private final MemoReminders memos;
    private final FollowUpPhases phases;

    private final int maxRunSeconds;

    FollowUpRun(JdbcClient jdbc, NotificationPublisher notifications, TaskFollowUp tasks, DateReminders dates,
            CaseReviewReminders reviews, MemoReminders memos, FollowUpPhases phases,
            @org.springframework.beans.factory.annotation.Value("${lawdesk.followup.max-run-seconds:1200}") int maxRunSeconds) {
        this.phases = phases;
        this.maxRunSeconds = maxRunSeconds;
        this.memos = memos;
        this.reviews = reviews;
        this.jdbc = jdbc;
        this.notifications = notifications;
        this.tasks = tasks;
        this.dates = dates;
    }

    private record Late(UUID id, UUID caseId, String requestNo, String status, UUID responsible, UUID specialist,
            String caseReferenceNo) {
    }

    /** The responsible member and the specialist of every hearing flagged for follow-up, raised in bulk (LD-080). */
    private int hearingsWithoutNextDate() {
        record Flagged(UUID id, UUID caseId, String reference, String date, UUID responsible, UUID specialist) {
        }
        List<Flagged> rows = jdbc.sql("""
                        select h.id, h.case_id, c.reference_no, h.hearing_date::text as d, h.responsible_member_id,
                               c.primary_member_id
                        from hearing h join legal_case c on c.id = h.case_id
                        where h.follow_up_flag order by h.hearing_date, h.id""")
                .query((rs, n) -> new Flagged(rs.getObject("id", UUID.class), rs.getObject("case_id", UUID.class),
                        rs.getString("reference_no"), rs.getString("d"), rs.getObject("responsible_member_id", UUID.class),
                        rs.getObject("primary_member_id", UUID.class)))
                .list();
        List<NotificationPublisher.Item> items = new java.util.ArrayList<>();
        for (Flagged row : rows) {
            for (UUID user : recipients(row.responsible(), row.specialist())) {
                items.add(new NotificationPublisher.Item(user, NotificationPublisher.HEARING_NO_NEXT_DATE, row.caseId(),
                        "HEARING:" + row.id(), Map.of("caseReferenceNo", row.reference(), "hearingDate", row.date()), null));
            }
        }
        return notifications.publishAll(items);
    }

    /** Marks the information requests that passed their date as overdue and tells who is responsible; {marked, raised}. */
    private int[] lateInfoRequests(LocalDate today) {
        int[] counts = new int[2];
        List<Late> late = jdbc.sql("""
                        select r.id, r.case_id, r.request_no, r.status, r.responsible_member_id, c.primary_member_id,
                               c.reference_no
                        from info_request r join legal_case c on c.id = r.case_id
                        where r.due_on < :today and r.status in ('SENT', 'AWAITING', 'PARTIAL', 'INCOMPLETE', 'OVERDUE')
                        order by r.due_on, r.id""")
                .param("today", today)
                .query((rs, n) -> new Late(rs.getObject("id", UUID.class), rs.getObject("case_id", UUID.class),
                        rs.getString("request_no"), rs.getString("status"),
                        rs.getObject("responsible_member_id", UUID.class), rs.getObject("primary_member_id", UUID.class),
                        rs.getString("reference_no")))
                .list();
        for (Late request : late) {
            if (request.status().equals("SENT") || request.status().equals("AWAITING")) {
                counts[0] += jdbc.sql("""
                                update info_request set status_before_overdue = status, status = 'OVERDUE',
                                    version = version + 1, updated_at = now() where id = :id
                                    and status in ('SENT', 'AWAITING')""")
                        .param("id", request.id()).update();
            }
            for (UUID user : recipients(request.responsible(), request.specialist())) {
                if (notifications.publish(user, NotificationPublisher.INFO_REQUEST_OVERDUE, request.caseId(),
                        "INFO_REQUEST:" + request.id(),
                        Map.of("requestNo", request.requestNo(), "caseReferenceNo", request.caseReferenceNo()))) {
                    counts[1]++;
                }
            }
        }
        return counts;
    }

    @Transactional
    public Result run() {
        // Only one run at a time, across every instance: the lock lives as long as this transaction. A second one is refused
        // and counted, never queued behind the first (LD-083).
        Boolean free = jdbc.sql("select pg_try_advisory_xact_lock(:key)").param("key", LOCK_KEY).query(Boolean.class).single();
        if (!Boolean.TRUE.equals(free)) {
            phases.refused();
            throw new com.lawdesk.api.ConflictException("A follow-up run is already in progress.");
        }
        // The lock goes with the transaction: when the run ends, fails, or the connection is lost. A run that outlasts the longest
        // it may take is ended by the database itself, which frees the lock, so a stuck run never blocks the next ones for good.
        jdbc.sql("select set_config('transaction_timeout', :limit, true)").param("limit", maxRunSeconds + "s").query().singleValue();
        phases.begin(jdbc.sql("select pg_backend_pid()").query(Integer.class).single());
        try {
            return runPhases();
        } finally {
            phases.end();
        }
    }

    private Result runPhases() {
        LocalDate today = LocalDate.now(ZONE);
        int[] marked = new int[1];
        int raised = 0;
        int[] late = phases.phase("late-info-requests", () -> lateInfoRequests(today));
        marked[0] = late[0];
        raised += late[1];
        raised += phases.phase("hearings-without-next-date", this::hearingsWithoutNextDate);
        // LD-056 (WP6): late and due tasks, then the notifications that depend on dates and on what happened.
        TaskFollowUp.Outcome taskOutcome = phases.phase("tasks", tasks::run);
        raised += taskOutcome.notifications();
        raised += dates.raise(phases);
        raised += phases.phase("case-reviews", reviews::raise);
        raised += phases.phase("memos", () -> memos.raise(today));
        return new Result(marked[0], raised, taskOutcome.lateTasks());
    }

    private static Set<UUID> recipients(UUID... users) {
        Set<UUID> out = new LinkedHashSet<>();
        for (UUID user : users) {
            if (user != null) {
                out.add(user);
            }
        }
        return out;
    }
}
