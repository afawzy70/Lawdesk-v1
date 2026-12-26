package com.lawdesk.cases;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.lawdesk.security.Permission;

/**
 * Who is to be told about the review of a case (LD-068): the enabled users who hold {@code CASE_REVIEW} through a role
 * other than the administrator's and may change that case, by the same database rule as everywhere else.
 */
@Component
public class CaseReviewers {

    /** The latest step of every case that was ever sent for review. */
    static final String LATEST = "(select distinct on (case_id) id, case_id, action, acted_at, acted_by from case_review"
            + " order by case_id, seq desc)";

    private final JdbcClient jdbc;

    CaseReviewers(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<UUID> of(UUID caseId) {
        return holding(Permission.CASE_REVIEW, caseId);
    }

    /**
     * The enabled users who hold {@code :permission} through a role other than the administrator's, each with what the rule
     * {@code case_changeable} needs of them: whether they may edit in scope and the scope tokens of their roles and of themselves.
     * Worked out once per user, not once per case and user (LD-085).
     */
    private static final String HOLDERS = """
            select u.id, sc.all_cases, sc.units, sc.types,
                   exists (select 1 from user_role ur join role_permission rp on rp.role_id = ur.role_id
                           where ur.user_id = u.id and rp.permission = 'CASE_EDIT_IN_SCOPE') as edit
            from app_user u
            cross join lateral (
                select coalesce(bool_or(s.scope_type = 'ALL'), false) as all_cases,
                       coalesce(string_agg(case s.scope_type when 'ORG_UNIT' then s.scope_ref
                                           when 'OWN_UNIT' then u.org_unit_id::text end, ','), '') as units,
                       coalesce(string_agg(case when s.scope_type = 'CASE_TYPE' then s.scope_ref end, ','), '') as types
                from access_scope s
                where (s.subject_type = 'USER' and s.subject_ref = u.id::text)
                   or (s.subject_type = 'ROLE' and s.subject_ref in (
                          select r.code from user_role ur join app_role r on r.id = ur.role_id where ur.user_id = u.id))
            ) sc
            where u.enabled
              and exists (select 1 from user_role ur join app_role r on r.id = ur.role_id
                          join role_permission rp on rp.role_id = r.id
                          where ur.user_id = u.id and rp.permission = :permission and r.code <> 'ADMIN')""";

    /** The same people by another permission, such as the supervisors who distribute a case's work (LD-069). */
    public List<UUID> holding(Permission permission, UUID caseId) {
        return jdbc.sql("select h.id from (" + HOLDERS + ") h"
                        + " where case_changeable(:caseId, h.id, h.edit, h.all_cases, h.units, h.types) order by h.id")
                .param("caseId", caseId).param("permission", permission.name()).query(UUID.class).list();
    }

    /** One reviewer of one waiting case. */
    public record Late(UUID reviewId, UUID caseId, String referenceNo, UUID reviewer) {
    }

    /**
     * Every case waiting for a reviewer since before {@code days} days ago with the people to tell about it, in one statement:
     * the same people {@link #of(UUID)} names for each case, by the same rule, without working the rule out once per case for
     * every user (LD-085). A case with nobody to tell is not listed.
     */
    public List<Late> lateWithReviewers(int days) {
        return jdbc.sql("""
                        with holders as (""" + HOLDERS + """
                        ), waiting as (
                            select l.id, l.case_id, c.reference_no, l.acted_at from """ + LATEST + """
                             l join legal_case c on c.id = l.case_id
                            where l.action = 'SUBMITTED' and c.status not in ('CLOSED', 'ARCHIVED')
                              and l.acted_at < now() - make_interval(days => :days)
                        )
                        select w.id, w.case_id, w.reference_no, h.id as reviewer
                        from waiting w join holders h
                          on case_changeable(w.case_id, h.id, h.edit, h.all_cases, h.units, h.types)
                        order by w.acted_at, w.id, h.id""")
                .param("days", days).param("permission", Permission.CASE_REVIEW.name())
                .query((rs, n) -> new Late(rs.getObject("id", UUID.class), rs.getObject("case_id", UUID.class),
                        rs.getString("reference_no"), rs.getObject("reviewer", UUID.class)))
                .list();
    }

    /** True while the case was sent for review or returned, and not yet approved. */
    public boolean awaiting(UUID caseId) {
        return jdbc.sql("select exists (select 1 from " + LATEST + " l where l.case_id = :caseId and l.action <> 'APPROVED')")
                .param("caseId", caseId).query(Boolean.class).single();
    }

    /** A case waiting for a reviewer since before {@code days} days ago. */
    public record Waiting(UUID reviewId, UUID caseId, String referenceNo) {
    }

    public List<Waiting> waitingLongerThan(int days) {
        return jdbc.sql("select l.id, l.case_id, c.reference_no from " + LATEST + " l join legal_case c on c.id = l.case_id"
                        + " where l.action = 'SUBMITTED' and c.status not in ('CLOSED', 'ARCHIVED')"
                        + " and l.acted_at < now() - make_interval(days => :days) order by l.acted_at, l.id")
                .param("days", days)
                .query((rs, n) -> new Waiting(rs.getObject("id", UUID.class), rs.getObject("case_id", UUID.class),
                        rs.getString("reference_no")))
                .list();
    }

    /** The configured number of days after which a waiting case is late; null when none was set. */
    public Integer lateAfterDays() {
        return jdbc.sql("select late_after_days from case_review_setting")
                .query((rs, n) -> rs.getObject(1, Integer.class)).list().stream()
                .filter(java.util.Objects::nonNull).findFirst().orElse(null);
    }
}
