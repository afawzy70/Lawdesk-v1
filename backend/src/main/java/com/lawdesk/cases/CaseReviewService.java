package com.lawdesk.cases;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.api.BusinessRuleException;
import com.lawdesk.api.ConflictException;
import com.lawdesk.api.FieldErrorException;
import com.lawdesk.api.NotFoundException;
import com.lawdesk.api.PageResponse;
import com.lawdesk.audit.AuditLog;
import com.lawdesk.notifications.NotificationPublisher;
import com.lawdesk.notifications.NotificationTypes;
import com.lawdesk.security.ActorRef;
import com.lawdesk.security.CurrentActor;
import com.lawdesk.security.Permission;

/**
 * LD-068: a case is sent for review, then approved with its importance or returned with what is missing. Whoever sent a
 * case does not approve it. The steps are kept as written; the case status and the work on the case are not touched.
 */
@Service
class CaseReviewService {

    static final String NOTHING_TO_DECIDE = "REVIEW_NOT_PENDING";
    static final String ALREADY_SENT = "REVIEW_ALREADY_SENT";
    static final String OWN_SUBMISSION = "REVIEW_OWN_SUBMISSION";

    record Submit(@Size(max = 1000) String note) {
    }

    record Decide(@NotNull UUID submissionId, @NotNull @Pattern(regexp = "APPROVE|RETURN") String decision,
            @Pattern(regexp = "LOW|NORMAL|HIGH|CRITICAL") String importance, @Size(max = 1000) String note) {
    }

    record Step(UUID id, String action, String note, String importance, Instant actedAt, String actedByName) {
    }

    /** {@code state} is NONE, PENDING, APPROVED or RETURNED; {@code history} is newest first. */
    record Review(String state, UUID submissionId, boolean canSubmit, boolean canDecide, boolean ownSubmission,
            String importance, boolean riskAssessed, List<Step> history) {
    }

    record Queued(UUID caseId, String referenceNo, String title, String state, Instant since, String byName) {
    }

    record Settings(@Min(1) @Max(365) Integer lateAfterDays) {
    }

    private record Latest(UUID id, String action, UUID actedBy) {
    }

    private final JdbcClient jdbc;
    private final CaseRepository cases;
    private final CaseAccessPolicy access;
    private final CaseTimeline timeline;
    private final CaseReviewers reviewers;
    private final NotificationPublisher notifications;
    private final CurrentActor currentActor;
    private final AuditLog audit;

    CaseReviewService(JdbcClient jdbc, CaseRepository cases, CaseAccessPolicy access, CaseTimeline timeline,
            CaseReviewers reviewers, NotificationPublisher notifications, CurrentActor currentActor, AuditLog audit) {
        this.jdbc = jdbc;
        this.cases = cases;
        this.access = access;
        this.timeline = timeline;
        this.reviewers = reviewers;
        this.notifications = notifications;
        this.currentActor = currentActor;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    Review view(UUID caseId) {
        access.requireView(caseId);
        return review(cases.find(caseId).orElseThrow(() -> new NotFoundException("case")));
    }

    @Transactional
    Review submit(UUID caseId, Submit request) {
        ActorRef actor = currentActor.require();
        access.requireChange(caseId);
        LegalCase legalCase = locked(caseId);
        Latest latest = latest(caseId);
        if (latest != null && !latest.action().equals("RETURNED")) {
            throw new BusinessRuleException(ALREADY_SENT, "the case is " + latest.action().toLowerCase(java.util.Locale.ROOT));
        }
        send(legalCase, Text.trimToNull(request.note()), actor);
        return review(legalCase);
    }

    /** The first sending of a case just registered, by the registration itself. */
    @Transactional
    void registered(LegalCase legalCase, ActorRef actor) {
        send(legalCase, null, actor);
    }

    @Transactional
    Review decide(UUID caseId, Decide request) {
        ActorRef actor = currentActor.require();
        access.requireDistribute(caseId, Permission.CASE_REVIEW);
        LegalCase legalCase = locked(caseId);
        Latest latest = latest(caseId);
        if (latest == null || !latest.action().equals("SUBMITTED")) {
            throw new BusinessRuleException(NOTHING_TO_DECIDE, "the case is not waiting for a review");
        }
        if (!latest.id().equals(request.submissionId())) {
            throw new ConflictException("the case was sent again since it was read");
        }
        boolean approve = request.decision().equals("APPROVE");
        String note = Text.trimToNull(request.note());
        if (approve) {
            if (request.importance() == null) {
                throw new FieldErrorException("importance", "NotNull");
            }
            if (latest.actedBy().equals(actor.id())) {
                throw new BusinessRuleException(OWN_SUBMISSION, "somebody else approves what you sent for review");
            }
        } else if (note == null) {
            throw new FieldErrorException("note", "NotBlank");
        }
        String action = approve ? "APPROVED" : "RETURNED";
        insert(caseId, action, note, approve ? request.importance() : null, actor);
        if (approve) {
            jdbc.sql("""
                            update legal_case set importance = :importance, version = version + 1, updated_at = now(),
                                   updated_by = :actor
                            where id = :id and importance is distinct from :importance""")
                    .param("importance", request.importance()).param("actor", actor.id()).param("id", caseId).update();
        }
        timeline.append(caseId, approve ? "CASE_REVIEW_APPROVED" : "CASE_REVIEW_RETURNED", CaseTimeline.fit(approve
                ? "Case approved, importance " + request.importance() : "Case returned: " + note), actor.id());
        audit.recordWithChange("CASE_REVIEW", actor.id(), actor.username(), "CASE", caseId.toString(),
                approve ? "approved " + request.importance() : "returned");
        if (!approve) {
            Set<UUID> told = new LinkedHashSet<>();
            if (legalCase.primaryMember() != null) {
                told.add(legalCase.primaryMember().id());
            }
            if (legalCase.alternateMember() != null) {
                told.add(legalCase.alternateMember().id());
            }
            told.add(latest.actedBy());
            told.remove(actor.id());
            told.forEach(user -> notifications.publish(user, NotificationTypes.CASE_RETURNED, caseId,
                    "CASE:" + caseId, Map.of("caseReferenceNo", legalCase.referenceNo()), latest.id().toString()));
        }
        return review(cases.find(caseId).orElseThrow());
    }

    /** The cases the user may see that wait for a reviewer or were returned, longest waiting first. */
    @Transactional(readOnly = true)
    PageResponse<Queued> queue(String state, Pageable pageable) {
        CaseAccessPolicy.Predicate visible = access.viewable("c");
        String from = " from " + CaseReviewers.LATEST + " l join legal_case c on c.id = l.case_id"
                + " join app_user u on u.id = l.acted_by where l.action = :action and c.status not in ('CLOSED', 'ARCHIVED')"
                + " and " + visible.sql();
        String action = state.equals("RETURNED") ? "RETURNED" : "SUBMITTED";
        long total = jdbc.sql("select count(*)" + from).params(visible.params()).param("action", action)
                .query(Long.class).single();
        List<Queued> items = jdbc.sql("select c.id, c.reference_no, c.title, l.acted_at, u.display_name" + from
                        + " order by l.acted_at, c.id limit :limit offset :offset")
                .params(visible.params()).param("action", action).param("limit", pageable.getPageSize())
                .param("offset", pageable.getOffset())
                .query((rs, n) -> new Queued(rs.getObject("id", UUID.class), rs.getString("reference_no"),
                        rs.getString("title"), action.equals("SUBMITTED") ? "PENDING" : "RETURNED",
                        rs.getTimestamp("acted_at").toInstant(), rs.getString("display_name")))
                .list();
        int pages = (int) Math.ceil((double) total / pageable.getPageSize());
        return new PageResponse<>(items, pageable.getPageNumber(), pageable.getPageSize(), total, pages);
    }

    @Transactional(readOnly = true)
    Settings settings() {
        return new Settings(reviewers.lateAfterDays());
    }

    /** The administrator or the legal affairs manager, as for the other alert periods. */
    @Transactional
    Settings save(Settings input) {
        ActorRef actor = currentActor.require();
        boolean allowed = jdbc.sql("""
                        select exists (select 1 from user_role ur join app_role r on r.id = ur.role_id
                                       where ur.user_id = :user and r.code in ('ADMIN', 'LEGAL_MANAGER'))""")
                .param("user", actor.id()).query(Boolean.class).single();
        if (!allowed) {
            throw new AccessDeniedException("the review period is set by the administrator or the legal affairs manager");
        }
        Integer before = reviewers.lateAfterDays();
        jdbc.sql("""
                        insert into case_review_setting (late_after_days, updated_by) values (:days, :actor)
                        on conflict (id) do update set late_after_days = :days, updated_at = now(), updated_by = :actor""")
                .param("days", input.lateAfterDays()).param("actor", actor.id()).update();
        audit.recordWithChange("CASE_REVIEW_SETTINGS", actor.id(), actor.username(), "CASE_REVIEW_SETTING", "settings",
                before + " -> " + input.lateAfterDays());
        return input;
    }

    private Review review(LegalCase legalCase) {
        UUID caseId = legalCase.id();
        UUID me = currentActor.require().id();
        Latest latest = latest(caseId);
        String state = latest == null ? "NONE" : latest.action().equals("SUBMITTED") ? "PENDING" : latest.action();
        boolean open = !legalCase.status().detailsReadOnly();
        boolean changes = access.mayChange(caseId);
        boolean pending = state.equals("PENDING");
        List<Step> history = jdbc.sql("""
                        select v.id, v.action, v.note, v.importance, v.acted_at, u.display_name
                        from case_review v join app_user u on u.id = v.acted_by
                        where v.case_id = :caseId order by v.seq desc""")
                .param("caseId", caseId)
                .query((rs, n) -> new Step(rs.getObject("id", UUID.class), rs.getString("action"), rs.getString("note"),
                        rs.getString("importance"), rs.getTimestamp("acted_at").toInstant(), rs.getString("display_name")))
                .list();
        boolean risk = jdbc.sql("select exists (select 1 from risk_assessment where case_id = :caseId)")
                .param("caseId", caseId).query(Boolean.class).single();
        String importance = jdbc.sql("select importance from legal_case where id = :caseId").param("caseId", caseId)
                .query((rs, n) -> rs.getString(1)).list().stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
        return new Review(state, pending ? latest.id() : null,
                open && changes && (state.equals("NONE") || state.equals("RETURNED")),
                open && changes && pending && currentActor.has(Permission.CASE_REVIEW),
                pending && latest.actedBy().equals(me), importance, risk, history);
    }

    /** Serialises the steps of one case and refuses a closed or archived one. */
    private LegalCase locked(UUID caseId) {
        jdbc.sql("select id from legal_case where id = :id for update").param("id", caseId).query(UUID.class).list();
        LegalCase legalCase = cases.find(caseId).orElseThrow(() -> new NotFoundException("case"));
        if (!com.lawdesk.security.AdminOverride.active() && legalCase.status().detailsReadOnly()) {
            throw new BusinessRuleException(CaseService.CASE_READ_ONLY, "case " + caseId + " is " + legalCase.status());
        }
        return legalCase;
    }

    private void send(LegalCase legalCase, String note, ActorRef actor) {
        UUID caseId = legalCase.id();
        UUID step = insert(caseId, "SUBMITTED", note, null, actor);
        timeline.append(caseId, "CASE_REVIEW_SUBMITTED", "Case sent for review", actor.id());
        audit.recordWithChange("CASE_REVIEW", actor.id(), actor.username(), "CASE", caseId.toString(), "submitted");
        reviewers.of(caseId).stream().filter(user -> !user.equals(actor.id()))
                .forEach(user -> notifications.publish(user, NotificationTypes.CASE_REVIEW_REQUESTED, caseId,
                        "CASE:" + caseId, Map.of("caseReferenceNo", legalCase.referenceNo()), step.toString()));
    }

    private UUID insert(UUID caseId, String action, String note, String importance, ActorRef actor) {
        return jdbc.sql("""
                        insert into case_review (case_id, action, note, importance, acted_by)
                        values (:caseId, :action, :note, :importance, :actor) returning id""")
                .param("caseId", caseId).param("action", action).param("note", note).param("importance", importance)
                .param("actor", actor.id()).query(UUID.class).single();
    }

    private Latest latest(UUID caseId) {
        return jdbc.sql("select id, action, acted_by from case_review where case_id = :caseId order by seq desc limit 1")
                .param("caseId", caseId)
                .query((rs, n) -> new Latest(rs.getObject("id", UUID.class), rs.getString("action"),
                        rs.getObject("acted_by", UUID.class)))
                .optional().orElse(null);
    }
}
