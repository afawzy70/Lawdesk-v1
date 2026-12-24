package com.lawdesk.proceedings;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.notifications.NotificationPublisher;
import com.lawdesk.notifications.NotificationTypes;

/**
 * LD-076: the correction procedures of a system administrator. Every one of them runs inside one transaction, under the
 * administrator's override (the controller opens it with the reason), so that what changed is logged in {@code admin_change_log}
 * with the row before and after, the user, the time and the reason. No database rule is switched off by any of them.
 */
@Service
class AdminCorrectionService {

    private final ProceedingService proceedings;
    private final JudgmentService judgments;
    private final PostJudgmentService postJudgments;
    private final NotificationPublisher notifications;
    private final JdbcClient jdbc;

    AdminCorrectionService(ProceedingService proceedings, JudgmentService judgments, PostJudgmentService postJudgments,
            NotificationPublisher notifications, JdbcClient jdbc) {
        this.proceedings = proceedings;
        this.judgments = judgments;
        this.postJudgments = postJudgments;
        this.notifications = notifications;
        this.jdbc = jdbc;
    }

    @Transactional
    ProceedingRequests.Response correctNumber(UUID id, AdminCorrectionRequests.CaseNumber request) {
        return proceedings.correctNumber(id, request.courtId(), request.courtCaseNumber(), request.courtCaseYear(), request.version());
    }

    @Transactional
    ProceedingRequests.Response correctStage(UUID id, AdminCorrectionRequests.StageFix request) {
        return proceedings.correctStage(id, request.stage(), request.parentProceedingId(),
                Boolean.TRUE.equals(request.earlierStagesUnrecorded()), request.authorityCapacities(), request.version());
    }

    @Transactional
    ProceedingRequests.Response startUnrecorded(UUID caseId, AdminCorrectionRequests.UnrecordedStart request) {
        return proceedings.createUnrecorded(caseId, new ProceedingRequests.Create(request.stage(), request.courtId(),
                request.courtCaseNumber(), request.courtCaseYear(), request.filingDate(), null, null, request.authorityCapacities()));
    }

    /**
     * Corrects a judgment that has a post-judgment record. Afterwards the period drafts follow the corrected date and the
     * researchers responsible for the case are told. A deadline named as the judgment's appeal deadline is not changed (its end
     * is entered by the people who own it); the notice says it needs a look.
     */
    @Transactional
    AdminCorrectionRequests.JudgmentFixed correctJudgment(UUID id, AdminCorrectionRequests.JudgmentFix request) {
        JudgmentRequests.Update update = new JudgmentRequests.Update(request.judgmentDate(), request.outcome(),
                request.effectOnAuthority(), request.summary(), request.finalJudgment(), null, request.version());
        JudgmentService.Corrected done = judgments.correctFrozen(id, update);
        int[] drafts = done.hadPostJudgmentRecord()
                ? postJudgments.recomputeDrafts(id, done.caseId(), request.judgmentDate(), request.reason())
                : new int[] {0, 0};
        boolean linked = jdbc.sql("select appeal_deadline_id is not null from judgment where id = :id").param("id", id)
                .query(Boolean.class).single();
        int told = 0;
        if (done.hadPostJudgmentRecord()) {
            var row = jdbc.sql("select reference_no, primary_member_id, alternate_member_id from legal_case where id = :id")
                    .param("id", done.caseId())
                    .query((rs, n) -> new Object[] {rs.getString(1), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class)})
                    .single();
            Set<UUID> users = new LinkedHashSet<>();
            if (row[1] != null) {
                users.add((UUID) row[1]);
            }
            if (row[2] != null) {
                users.add((UUID) row[2]);
            }
            String token = request.judgmentDate() + ":" + request.outcome() + ":" + request.version();
            for (UUID user : users) {
                if (notifications.publish(user, NotificationTypes.JUDGMENT_CORRECTED, done.caseId(), "JUDGMENT:" + id,
                        Map.of("caseReferenceNo", (String) row[0], "judgmentDate", request.judgmentDate().toString()), token)) {
                    told++;
                }
            }
        }
        return new AdminCorrectionRequests.JudgmentFixed(done.judgment(), drafts[0], drafts[1], linked, told);
    }
}
