package com.lawdesk.platform;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Removes the cases a Phase 5 test created, and everything that hangs off them, in foreign-key order. Spring caches one
 * database for every test class with the same configuration, and {@code CaseSearchApiTest} inserts fixed reference
 * numbers (the first generated one is {@code LD-2026-00001}); a case left behind by another class would make it fail
 * depending on the order the classes run in. The reference counter is left alone on purpose: resetting it would hand
 * the next test the number {@code 00001} again.
 */
public final class OperationsTestData {

    private OperationsTestData() {
    }

    public static void deleteAll(JdbcTemplate jdbc) {
        // LD-061: post-judgment records are never deleted by the application (a trigger refuses it), so tests truncate them
        // before anything removes judgments, proceedings or case parties.
        jdbc.execute("truncate judgment_appeal_document, judgment_appeal, judgment_appeal_decision, judgment_status_history, judgment_party_deadline, judgment_litigant, judgment_procedural");
        // LD-059 (WP10): the assistant's drafts and sessions hang off users and cases. Its query log is append-only and keeps no foreign keys.
        jdbc.update("delete from assistant_output");
        jdbc.update("delete from assistant_session");
        // LD-057 (WP9), children before parents: settlements, directives, templates and the lists members added to.
        jdbc.update("delete from settlement_document");
        jdbc.update("delete from settlement_history");
        jdbc.update("delete from settlement");
        jdbc.update("delete from directive");
        jdbc.update("delete from form_template_version");
        jdbc.update("delete from form_template");
        jdbc.update("delete from managed_list_value where origin = 'PROPOSED'");
        jdbc.update("update managed_list_value set active = true, label_en = null where origin = 'DOCUMENT'");
        // LD-054 (WP4): deadlines hang off cases and documents; the test-only rules, holidays and lead times go too.
        jdbc.update("update judgment set appeal_deadline_id = null where appeal_deadline_id is not null");
        jdbc.update("delete from deadline");
        jdbc.update("delete from deadline_reminder_setting");
        jdbc.update("delete from official_holiday");
        jdbc.update("delete from deadline_rule");
        // LD-053 (WP3), children before parents: notifications, information requests, risk assessments and case links.
        jdbc.update("delete from notification");
        // LD-056 (WP6): calendar dates and notification preferences, task history (it goes with its task).
        jdbc.update("delete from calendar_date");
        jdbc.update("delete from notification_preference");
        jdbc.update("delete from info_follow_up");
        jdbc.update("delete from info_reply");
        jdbc.update("delete from gap_followup");
        jdbc.update("delete from info_request");
        jdbc.update("delete from risk_remediation");
        jdbc.update("delete from risk_assessment_element");
        jdbc.update("delete from risk_assessment");
        jdbc.update("delete from case_link");
        // LD-050: access records hang off cases, users and the organisation tree.
        // LD-052: a library judgment used in a case hangs off the case.
        jdbc.update("delete from case_precedent_link");
        jdbc.update("delete from case_duplicate_hint");
        jdbc.update("delete from case_party_counsel");
        PleadingsTestData.deleteAll(jdbc);
        jdbc.update("delete from case_org_involvement");
        jdbc.update("delete from case_grant");
        jdbc.update("delete from access_scope where subject_type = 'USER'");
        // Phase 5, children before parents.
        jdbc.update("delete from case_note");
        jdbc.execute("truncate change_request_event, change_request"); // LD-073: history rows
        ArchiveTestData.deleteDocuments(jdbc);
        jdbc.update("delete from task");
        jdbc.update("delete from expert_session");
        jdbc.update("delete from expert_referral");
        jdbc.update("delete from expert");
        jdbc.execute("truncate hearing_assignee_request"); // LD-069: history rows
        jdbc.execute("truncate case_status_history"); // LD-076: history rows
        jdbc.execute("truncate judgment_attendance, legal_document_filing, legal_document_plan, legal_document_claim, legal_document_defense, memo_alert_setting"); // LD-070
        jdbc.update("delete from hearing where adjourned_from_id is not null");
        jdbc.update("delete from hearing");
        // Phase 4: a cassation attacks an appeal, an appeal a first-instance proceeding.
        jdbc.update("delete from special_decision");
        jdbc.update("delete from judgment");
        jdbc.update("delete from proceeding where stage = 'CASSATION'");
        jdbc.update("delete from proceeding where stage = 'APPEAL'");
        jdbc.update("delete from proceeding");
        jdbc.update("delete from court");
        // Phase 3.
        jdbc.execute("truncate case_party_departed"); // LD-066: append-only history of former parties
        jdbc.update("delete from case_party");
        jdbc.execute("truncate case_review"); // LD-068: append-only review steps
        jdbc.execute("truncate case_assignment"); // LD-067: history rows are never deleted one by one
        jdbc.update("delete from case_event");
        jdbc.update("delete from legal_case");
        jdbc.update("update app_user set org_unit_id = null where org_unit_id is not null");
        jdbc.update("delete from org_unit");
    }
}
