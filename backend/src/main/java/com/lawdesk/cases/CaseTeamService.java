package com.lawdesk.cases;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.api.BusinessRuleException;
import com.lawdesk.api.ConflictException;
import com.lawdesk.api.FieldErrorException;
import com.lawdesk.api.NotFoundException;
import com.lawdesk.audit.AuditLog;
import com.lawdesk.security.ActorRef;
import com.lawdesk.security.CurrentActor;
import com.lawdesk.security.Permission;
import com.lawdesk.users.UserDirectory;

/**
 * LD-067: further members of a case (principal or assistant) and the history of every assignment. The primary and
 * alternate members keep their own screen and endpoint; the database mirrors them into the same history.
 */
@Service
class CaseTeamService {

    record NewMember(@NotNull UUID memberId, @NotNull @Pattern(regexp = "PRINCIPAL|ASSISTANT") String role) {
    }

    record Assignment(UUID id, UUID memberId, String memberName, String role, Instant startedAt, Instant endedAt) {
    }

    record OpenTask(UUID id, String title, LocalDate dueDate, long version) {
    }

    record OpenHearing(UUID id, LocalDate hearingDate, long version) {
    }

    record OpenItems(List<OpenTask> tasks, List<OpenHearing> hearings) {
    }

    private final JdbcClient jdbc;
    private final CaseRepository cases;
    private final CaseAccessPolicy access;
    private final CaseTimeline timeline;
    private final UserDirectory users;
    private final CurrentActor currentActor;
    private final AuditLog audit;

    CaseTeamService(JdbcClient jdbc, CaseRepository cases, CaseAccessPolicy access, CaseTimeline timeline,
            UserDirectory users, CurrentActor currentActor, AuditLog audit) {
        this.jdbc = jdbc;
        this.cases = cases;
        this.access = access;
        this.timeline = timeline;
        this.users = users;
        this.currentActor = currentActor;
        this.audit = audit;
    }

    /** Current assignments first, then the ended ones, latest end first. */
    @Transactional(readOnly = true)
    List<Assignment> history(UUID caseId) {
        access.requireView(caseId);
        return rows(caseId);
    }

    @Transactional
    List<Assignment> add(UUID caseId, NewMember request) {
        ActorRef actor = currentActor.require();
        LegalCase legalCase = changeable(caseId);
        if (!users.isLegalDepartmentMember(request.memberId())) {
            throw new BusinessRuleException(CaseService.MEMBER_NOT_ELIGIBLE,
                    "memberId is not an active legal department member");
        }
        if (is(legalCase.primaryMember(), request.memberId()) || is(legalCase.alternateMember(), request.memberId())) {
            throw new ConflictException("the member is assigned to the case already");
        }
        try {
            jdbc.sql("""
                            insert into case_assignment (case_id, member_id, role, started_at, started_by)
                            values (:caseId, :member, :role, now(), :actor)""")
                    .param("caseId", caseId).param("member", request.memberId()).param("role", request.role())
                    .param("actor", actor.id()).update();
        } catch (DuplicateKeyException e) {
            throw new ConflictException("the member is assigned to the case already");
        }
        record(caseId, request.memberId(), request.role(), true, actor);
        return rows(caseId);
    }

    @Transactional
    void end(UUID caseId, UUID assignmentId) {
        ActorRef actor = currentActor.require();
        changeable(caseId);
        // Only further members are ended here: the primary and alternate change through the assignment of the case.
        Assignment current = rows(caseId).stream().filter(a -> a.id().equals(assignmentId) && a.endedAt() == null
                        && (a.role().equals("PRINCIPAL") || a.role().equals("ASSISTANT")))
                .findFirst().orElseThrow(() -> new NotFoundException("assignment"));
        if (jdbc.sql("update case_assignment set ended_at = now(), ended_by = :actor where id = :id and ended_at is null")
                .param("actor", actor.id()).param("id", assignmentId).update() == 0) {
            throw new ConflictException("the assignment has ended already");
        }
        record(caseId, current.memberId(), current.role(), false, actor);
    }

    /** The unfinished tasks and scheduled hearings of the case that name this member. */
    @Transactional(readOnly = true)
    OpenItems openItems(UUID caseId, String member) {
        access.requireDistribute(caseId, Permission.ASSIGN_CASE);
        if (member == null) {
            throw new FieldErrorException("memberId", "NotNull");
        }
        UUID memberId = Text.id(member, "member");
        List<OpenTask> tasks = jdbc.sql("""
                        select id, title, due_date, version from task
                        where case_id = :caseId and assignee_id = :member and status not in ('COMPLETED', 'CANCELLED')
                        order by due_date nulls last, id""")
                .param("caseId", caseId).param("member", memberId)
                .query((rs, n) -> new OpenTask(rs.getObject("id", UUID.class), rs.getString("title"),
                        rs.getObject("due_date", LocalDate.class), rs.getLong("version")))
                .list();
        List<OpenHearing> hearings = jdbc.sql("""
                        select id, hearing_date, version from hearing
                        where case_id = :caseId and responsible_member_id = :member and status = 'SCHEDULED'
                        order by hearing_date, id""")
                .param("caseId", caseId).param("member", memberId)
                .query((rs, n) -> new OpenHearing(rs.getObject("id", UUID.class),
                        rs.getObject("hearing_date", LocalDate.class), rs.getLong("version")))
                .list();
        return new OpenItems(tasks, hearings);
    }

    private LegalCase changeable(UUID caseId) {
        LegalCase legalCase = cases.find(caseId).orElseThrow(() -> new NotFoundException("case"));
        access.requireDistribute(caseId, Permission.ASSIGN_CASE);
        if (!com.lawdesk.security.AdminOverride.active() && legalCase.status() == CaseStatus.ARCHIVED) {
            throw new BusinessRuleException(CaseService.CASE_READ_ONLY, "an archived case is read-only");
        }
        return legalCase;
    }

    private static boolean is(MemberRef member, UUID id) {
        return member != null && member.id().equals(id);
    }

    private void record(UUID caseId, UUID member, String role, boolean added, ActorRef actor) {
        String name = users.find(member).map(u -> u.displayName()).orElse("—");
        timeline.append(caseId, CaseTimeline.CASE_ASSIGNED, CaseTimeline.fit((added ? "Added " : "Ended ")
                + role.toLowerCase(java.util.Locale.ROOT) + " member: " + name), actor.id());
        // The audit reason holds 64 characters.
        audit.recordWithChange("CASE_ASSIGNMENT_CHANGE", actor.id(), actor.username(), "CASE", caseId.toString(),
                role.toLowerCase(java.util.Locale.ROOT) + (added ? "+" : "-") + member);
    }

    private List<Assignment> rows(UUID caseId) {
        return jdbc.sql("""
                        select a.id, a.member_id, u.display_name, a.role, a.started_at, a.ended_at
                        from case_assignment a join app_user u on u.id = a.member_id
                        where a.case_id = :caseId
                        order by a.ended_at desc nulls first, a.started_at, u.display_name""")
                .param("caseId", caseId)
                .query((rs, n) -> new Assignment(rs.getObject("id", UUID.class), rs.getObject("member_id", UUID.class),
                        rs.getString("display_name"), rs.getString("role"), instant(rs.getTimestamp("started_at")),
                        instant(rs.getTimestamp("ended_at"))))
                .list();
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }
}
