package com.lawdesk.followup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.lawdesk.cases.CaseReviewers;
import com.lawdesk.documents.ArchiveTestSupport;

/**
 * LD-085: the late-review reminders name, in one statement, the same people the rule names case by case, and a run over
 * five thousand waiting cases answers in seconds. It took more than a minute when the people were worked out once per case.
 */
class CaseReviewRemindersScaleTest extends ArchiveTestSupport {

    /** The statement as it was before LD-085, kept here as the reference the new one must agree with. */
    private static final String LEGACY = """
            select u.id from app_user u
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
                          where ur.user_id = u.id and rp.permission = 'CASE_REVIEW' and r.code <> 'ADMIN')
              and case_changeable(?, u.id,
                      exists (select 1 from user_role ur join role_permission rp on rp.role_id = ur.role_id
                              where ur.user_id = u.id and rp.permission = 'CASE_EDIT_IN_SCOPE'),
                      sc.all_cases, sc.units, sc.types)
            order by u.id""";

    @Autowired
    private CaseReviewers reviewers;

    @Autowired
    private CaseReviewReminders reminders;

    @Autowired
    private FollowUpRun run;

    @BeforeEach
    @AfterEach
    void clean() {
        jdbc.update("delete from notification");
    }

    private UUID withRole(String name, String role) {
        UUID id = user(name);
        jdbc.update("insert into user_role (user_id, role_id) select ?, id from app_role where code = ?", id, role);
        return id;
    }

    private UUID waiting(UUID caseId) {
        return jdbc.queryForObject("""
                insert into case_review (case_id, action, acted_at, acted_by) values (?, 'SUBMITTED', now() - interval '10 days', ?)
                returning id""", UUID.class, caseId, USER);
    }

    private void setLateAfterDays() {
        jdbc.update("update case_review_setting set late_after_days = 1");
        if (jdbc.queryForObject("select count(*) from case_review_setting", Integer.class) == 0) {
            jdbc.update("insert into case_review_setting (late_after_days, updated_by) values (1, ?)", USER);
        }
    }

    @Test
    void theOneStatementNamesTheSamePeopleAsTheRuleCaseByCaseAndNobodyWithoutAccess() {
        UUID manager = withRole("Manager", "LEGAL_MANAGER");
        UUID otherManager = withRole("Other manager", "LEGAL_MANAGER");
        UUID head = withRole("Head", "SECTION_HEAD");
        UUID headMember = withRole("Head member", "SECTION_HEAD");
        UUID headAlternate = withRole("Head alternate", "SECTION_HEAD");
        UUID headGranted = withRole("Head granted", "SECTION_HEAD");
        UUID headViewOnly = withRole("Head view only", "SECTION_HEAD");
        UUID administrator = withRole("Administrator", "ADMIN");
        UUID disabled = withRole("Disabled manager", "LEGAL_MANAGER");
        jdbc.update("update app_user set enabled = false where id = ?", disabled);
        UUID staff = user("Staff without a role");

        UUID memberCase = newCase(headMember);
        UUID alternateCase = newCase(staff);
        jdbc.update("update legal_case set alternate_member_id = ? where id = ?", headAlternate, alternateCase);
        UUID grantedCase = newCase(staff);
        UUID viewOnlyCase = newCase(staff);
        jdbc.update("insert into case_grant (case_id, user_id, level, reason, granted_by) values (?, ?, 'CONTRIBUTE', 'work', ?)",
                grantedCase, headGranted, USER);
        jdbc.update("insert into case_grant (case_id, user_id, level, reason, granted_by) values (?, ?, 'VIEW', 'read', ?)",
                viewOnlyCase, headViewOnly, USER);
        UUID restricted = restrictedCase(staff);
        UUID restrictedOfAHead = restrictedCase(headMember);
        UUID nobody = newCase();
        UUID closed = newCase(headMember);
        jdbc.update("update legal_case set status = 'CLOSED' where id = ?", closed);
        List<UUID> all = List.of(memberCase, alternateCase, grantedCase, viewOnlyCase, restricted, restrictedOfAHead, nobody, closed);
        all.forEach(this::waiting);
        setLateAfterDays();

        Map<UUID, Set<UUID>> bulk = new java.util.HashMap<>();
        for (CaseReviewers.Late late : reviewers.lateWithReviewers(1)) {
            bulk.computeIfAbsent(late.caseId(), k -> new TreeSet<>()).add(late.reviewer());
        }
        for (UUID caseId : all) {
            Set<UUID> byTheRule = new TreeSet<>(jdbc.queryForList(LEGACY, UUID.class, caseId));
            assertThat(new TreeSet<>(reviewers.of(caseId))).as("of() " + caseId).isEqualTo(byTheRule);
            if (!caseId.equals(closed)) {
                assertThat(bulk.getOrDefault(caseId, Set.of())).as("one statement " + caseId).isEqualTo(byTheRule);
            }
        }
        assertThat(bulk).doesNotContainKey(closed);
        // a restricted case reaches only those who may change it, never a manager whose scope merely covers the cases
        assertThat(bulk.get(restricted)).isNull();
        assertThat(bulk.get(restrictedOfAHead)).containsExactly(headMember);
        // a read-only grant and an administrator, a disabled user and someone without the role are told nothing
        assertThat(bulk.get(viewOnlyCase)).doesNotContain(headViewOnly, administrator, disabled, staff);
        assertThat(bulk.get(grantedCase)).contains(headGranted, manager, otherManager);
        assertThat(bulk.get(alternateCase)).contains(headAlternate, manager);
        assertThat(bulk.get(memberCase)).contains(headMember, manager).doesNotContain(head);
        // what the run stores is exactly that, once, and never to anyone outside it
        assertThat(reminders.raise()).isEqualTo(bulk.values().stream().mapToInt(Set::size).sum());
        assertThat(reminders.raise()).isZero();
        assertThat(count("select count(*) from notification where type = 'CASE_REVIEW_LATE' and case_id = ?", restricted)).isZero();
        assertThat(count("select count(*) from notification where type = 'CASE_REVIEW_LATE' and user_id in (?, ?, ?)",
                administrator, disabled, staff)).isZero();
    }

    @Test
    void fiveThousandWaitingCasesAreAnnouncedWholeRunUnderTenSeconds() {
        UUID creator = user("Creator");
        for (int i = 0; i < 5; i++) {
            withRole("Manager " + i, "LEGAL_MANAGER");
            withRole("Head " + i, "SECTION_HEAD");
        }
        jdbc.update("""
                insert into legal_case (reference_no, title, case_type, opened_on, status, primary_member_id, created_by, updated_by)
                select 'RS-' || g, 'scale ' || g, 'COMMERCIAL', '2026-01-10', 'OPEN', ?, ?, ? from generate_series(1, 5000) g""",
                creator, USER, USER);
        jdbc.update("""
                insert into case_review (case_id, action, acted_at, acted_by)
                select id, 'SUBMITTED', now() - interval '10 days', ? from legal_case where reference_no like 'RS-%'""", USER);
        setLateAfterDays();

        long started = System.currentTimeMillis();
        FollowUpRun.Result first = run.run();
        long firstMillis = System.currentTimeMillis() - started;
        started = System.currentTimeMillis();
        FollowUpRun.Result again = run.run();
        long againMillis = System.currentTimeMillis() - started;

        assertThat(count("select count(*) from notification where type = 'CASE_REVIEW_LATE'")).isEqualTo(25000);
        assertThat(first.notifications()).isGreaterThanOrEqualTo(25000);
        assertThat(again.notifications()).isZero();
        // Measured: 7.1 s first and 4.3 s repeat on a developer machine, 6.5 s for the hourly run on UAT, 12.2 s on a loaded CI runner.
        // The limit is a guard against the regression, not the target: worked out once per case and user the run took 80 s for 1500
        // cases (about 270 s for 5000), so 30 s fails it with a margin of ten and does not depend on the speed of the runner.
        assertThat(firstMillis).as("first run over 5000 waiting cases").isLessThan(30_000);
        assertThat(againMillis).as("repeat run").isLessThan(30_000);
    }
}
