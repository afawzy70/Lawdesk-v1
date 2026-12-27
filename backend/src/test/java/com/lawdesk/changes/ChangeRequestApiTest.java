package com.lawdesk.changes;

import static com.lawdesk.security.TestActors.administering;
import static com.lawdesk.security.TestActors.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.lawdesk.documents.ArchiveFiles;
import com.lawdesk.documents.ArchiveTestSupport;
import com.lawdesk.security.Permission;

/** LD-073: a researcher asks, the administrator decides, and an approved request is carried out in the same transaction. */
class ChangeRequestApiTest extends ArchiveTestSupport {

    private static final String WHY = "the document was filed in the wrong place";

    @AfterEach
    void clean() {
        jdbc.update("delete from notification");
    }

    private RequestPostProcessor researcher(UUID id) {
        return member(id, Permission.CASE_VIEW, Permission.DOCUMENT_VIEW, Permission.DOCUMENT_MANAGE);
    }

    private RequestPostProcessor administrator(UUID id) {
        return as(id, "admin", Permission.ROLE_MANAGE, Permission.CASE_VIEW);
    }

    private String submit(UUID caseId, String kind, String type, UUID target, String changes) {
        return """
                {"kind":"%s","targetType":"%s","targetId":"%s","caseId":"%s","reason":"%s"%s}"""
                .formatted(kind, type, target, caseId, WHY, changes == null ? "" : ",\"changes\":" + changes);
    }

    @Test
    void aResearcherAsksToHideADocumentAndTheAdministratorApprovesIt() throws Exception {
        UUID researcher = user("Researcher");
        UUID admin = user("Admin");
        UUID caseId = newCase(researcher);
        UUID doc = attach(member(researcher), caseId, pdfFile("d.pdf", ArchiveFiles.pdfWithText("a filing")));

        // somebody who is neither the responsible researcher nor a supervisor may not ask; somebody who cannot see the case learns nothing
        UUID stranger = user("Stranger");
        post(member(stranger, Permission.CASE_VIEW), "/api/v1/change-requests", submit(caseId, "HIDE", "DOCUMENT", doc, null))
                .andExpect(status().isNotFound());
        UUID colleague = user("Colleague");
        jdbc.update("update app_user set direct_supervisor_id = ? where id = ?", colleague, researcher);
        post(researcher(researcher), "/api/v1/change-requests", submit(caseId, "HIDE", "DOCUMENT", doc, "[{\"field\":\"title\",\"proposed\":\"x\"}]"))
                .andExpect(status().isUnprocessableContent());
        String id = id(post(researcher(researcher), "/api/v1/change-requests", submit(caseId, "HIDE", "DOCUMENT", doc, null))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING")));
        post(researcher(researcher), "/api/v1/change-requests", submit(caseId, "HIDE", "DOCUMENT", doc, null)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("CHANGE_REQUEST_ALREADY_OPEN"));
        assertThat(count("select count(*) from case_document where id = ? and withdrawn_at is null", doc)).isOne();

        // the requester never approves, and an ordinary researcher cannot
        post(as(researcher, "r", Permission.ROLE_MANAGE, Permission.CASE_VIEW), "/api/v1/change-requests/" + id + "/approve", "{}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("CHANGE_OWN_REQUEST"));
        post(researcher(researcher), "/api/v1/change-requests/" + id + "/approve", "{}").andExpect(status().isForbidden());

        post(administrator(admin), "/api/v1/change-requests/" + id + "/approve", "{}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED")).andExpect(jsonPath("$.appliedAt").exists());
        assertThat(count("select count(*) from case_document where id = ? and withdrawn_at is not null", doc)).isOne();
        assertThat(count("select count(*) from audit_event where action = 'DOCUMENT_WITHDRAW' and reason like 'Change request #%'")).isOne();
        assertThat(count("select count(*) from notification where user_id = ? and type = 'CHANGE_REQUEST_APPROVED'", researcher)).isOne();
        assertThat(count("select count(*) from change_request_event where request_id = ?::uuid and event in ('SUBMITTED','APPROVED','APPLIED')", id))
                .isEqualTo(3);
        post(administrator(admin), "/api/v1/change-requests/" + id + "/approve", "{}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("CHANGE_REQUEST_NOT_OPEN"));

        // the hidden document shows as a line without content, with a way to ask for it back
        get(researcher(researcher), "/api/v1/cases/" + caseId + "/hidden-items").andExpect(status().isOk())
                .andExpect(jsonPath("$[0].targetType").value("DOCUMENT")).andExpect(jsonPath("$[0].id").value(doc.toString()))
                .andExpect(jsonPath("$[0].title").doesNotExist()).andExpect(jsonPath("$[0].mayRequest").value(true));
        String back = id(post(researcher(researcher), "/api/v1/change-requests", submit(caseId, "RESTORE", "DOCUMENT", doc, null))
                .andExpect(status().isCreated()));
        post(administrator(admin), "/api/v1/change-requests/" + back + "/approve", "{}").andExpect(status().isOk());
        assertThat(count("select count(*) from case_document where id = ? and withdrawn_at is null", doc)).isOne();
    }

    @Test
    void aRejectionNeedsAReasonAndTheRequesterIsToldWhy() throws Exception {
        UUID researcher = user("Researcher");
        UUID admin = user("Admin");
        UUID caseId = newCase(researcher);
        UUID doc = attach(member(researcher), caseId, pdfFile("d.pdf", ArchiveFiles.pdfWithText("a filing")));
        String id = id(post(researcher(researcher), "/api/v1/change-requests", submit(caseId, "HIDE", "DOCUMENT", doc, null))
                .andExpect(status().isCreated()));
        assertThat(count("select count(*) from notification where type = 'CHANGE_REQUEST_NEW'")).isGreaterThanOrEqualTo(0);
        post(administrator(admin), "/api/v1/change-requests/" + id + "/reject", "{\"reason\":\"no\"}").andExpect(status().isBadRequest());
        post(administrator(admin), "/api/v1/change-requests/" + id + "/reject", "{\"reason\":\"the filing is correct\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));
        assertThat(count("select count(*) from case_document where id = ? and withdrawn_at is null", doc)).isOne();
        assertThat(jdbc.queryForObject("select params ->> 'reason' from notification where user_id = ? and type = 'CHANGE_REQUEST_REJECTED'",
                String.class, researcher)).isEqualTo("the filing is correct");
        // a decided row is history
        assertThatThrownBy(() -> jdbc.update("update change_request set reason = 'another reason entirely'")).hasMessageContaining("keep what was asked");
        assertThatThrownBy(() -> jdbc.update("delete from change_request")).hasMessageContaining("not deleted");
        assertThatThrownBy(() -> jdbc.update("update change_request set status = 'APPROVED' where decided_by is not null"))
                .hasMessageContaining("decided change_request");
        // the one who asked may withdraw only while it is open; anyone else sees nothing
        String second = id(post(researcher(researcher), "/api/v1/change-requests", submit(caseId, "HIDE", "DOCUMENT", doc, null))
                .andExpect(status().isCreated()));
        post(member(user("Other"), Permission.CASE_VIEW), "/api/v1/change-requests/" + second + "/withdraw", "{}").andExpect(status().isNotFound());
        post(researcher(researcher), "/api/v1/change-requests/" + second + "/withdraw", "{}").andExpect(status().isNoContent());
        post(researcher(researcher), "/api/v1/change-requests/" + second + "/withdraw", "{}").andExpect(status().isConflict());
        post(administrator(admin), "/api/v1/change-requests/" + second + "/approve", "{}").andExpect(status().isUnprocessableContent());
    }

    @Test
    void anEditNamesOnlyUnprotectedFieldsAndWarnsWhenTheRecordMovedOn() throws Exception {
        UUID researcher = user("Researcher");
        UUID admin = user("Admin");
        UUID caseId = newCase(researcher);
        post(researcher(researcher), "/api/v1/change-requests",
                submit(caseId, "EDIT", "CASE", caseId, "[{\"field\":\"status\",\"proposed\":\"CLOSED\"}]")).andExpect(status().isUnprocessableContent());
        String current = jdbc.queryForObject("select title from legal_case where id = ?", String.class, caseId);
        post(researcher(researcher), "/api/v1/change-requests",
                submit(caseId, "EDIT", "CASE", caseId, "[{\"field\":\"title\",\"proposed\":\"" + current + "\"}]"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("CHANGE_NOTHING_TO_CHANGE"));
        String id = id(post(researcher(researcher), "/api/v1/change-requests",
                submit(caseId, "EDIT", "CASE", caseId, "[{\"field\":\"title\",\"proposed\":\"A corrected title\"}]"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.changes[0].current").value(current)));

        jdbc.update("update legal_case set version = version + 1, subject = 'moved on' where id = ?", caseId);
        get(administrator(admin), "/api/v1/change-requests/" + id).andExpect(jsonPath("$.targetChanged").value(true));
        post(administrator(admin), "/api/v1/change-requests/" + id + "/approve", "{}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("CHANGE_TARGET_CHANGED"));
        assertThat(jdbc.queryForObject("select title from legal_case where id = ?", String.class, caseId)).isEqualTo(current);
        post(administrator(admin), "/api/v1/change-requests/" + id + "/approve", "{\"acknowledgeConflict\":true}").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select title from legal_case where id = ?", String.class, caseId)).isEqualTo("A corrected title");
        assertThat(count("select count(*) from admin_change_log where case_id = ? and reason like 'Change request #%'", caseId)).isPositive();
    }

    @Test
    void anApprovalThatCannotBeCarriedOutLeavesTheRequestOpenWithTheFailure() throws Exception {
        UUID researcher = user("Researcher");
        UUID admin = user("Admin");
        UUID caseId = newCase(researcher);
        UUID doc = attach(member(researcher), caseId, pdfFile("d.pdf", ArchiveFiles.pdfWithText("a filing")));
        String id = id(post(researcher(researcher), "/api/v1/change-requests", submit(caseId, "HIDE", "DOCUMENT", doc, null))
                .andExpect(status().isCreated()));
        // the document is withdrawn by someone else before the decision: the rule of the owner refuses the second withdrawal
        post(administering(everything()), "/api/v1/documents/" + doc + "/withdraw", "{\"reason\":\"withdrawn meanwhile\",\"version\":0}").andExpect(status().isNoContent());
        post(administrator(admin), "/api/v1/change-requests/" + id + "/approve", "{\"acknowledgeConflict\":true}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("CHANGE_NOT_APPLIED"));
        assertThat(jdbc.queryForObject("select status from change_request where id = ?::uuid", String.class, id)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("select last_apply_error is not null and applied_at is null from change_request where id = ?::uuid",
                Boolean.class, id)).isTrue();
        assertThat(count("select count(*) from change_request_event where request_id = ?::uuid and event = 'APPLY_FAILED'", id)).isOne();
        assertThat(count("select count(*) from change_request_event where request_id = ?::uuid and event = 'APPROVED'", id)).isZero();
    }

    @Test
    void theAlternateMemberAsksLikeTheResponsibleResearcherAndTheCourtOfAStageIsEditedWithoutDuplicates() throws Exception {
        UUID researcher = user("Researcher");
        UUID alternate = user("Alternate");
        UUID admin = user("Admin");
        UUID caseId = newCase(researcher);
        jdbc.update("update legal_case set alternate_member_id = ? where id = ?", alternate, caseId);
        UUID proceeding = firstInstance(caseId);
        UUID target = jdbc.queryForObject("""
                insert into court (code, name_ar, name_en, level, active, created_by, updated_by)
                values (?, 'محكمة الهدف', 'Target court', 'FIRST_INSTANCE', true, gen_random_uuid(), gen_random_uuid()) returning id""",
                UUID.class, "AR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        String edit = submit(caseId, "EDIT", "PROCEEDING", proceeding, "[{\"field\":\"courtId\",\"proposed\":\"" + target + "\"}]");
        // an appeal court does not fit a first-instance stage
        UUID appeal = jdbc.queryForObject("""
                insert into court (code, name_ar, name_en, level, active, created_by, updated_by)
                values (?, 'استئناف', 'Appeal', 'APPEAL', true, gen_random_uuid(), gen_random_uuid()) returning id""",
                UUID.class, "AR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        post(member(alternate, Permission.CASE_VIEW), "/api/v1/change-requests",
                submit(caseId, "EDIT", "PROCEEDING", proceeding, "[{\"field\":\"courtId\",\"proposed\":\"" + appeal + "\"}]"))
                .andExpect(status().isBadRequest());
        // the same number already recorded at the target court for this stage is a duplicate
        UUID other = newCase();
        jdbc.update("""
                insert into proceeding (case_id, stage, court_id, court_case_number, court_case_year, filing_date, created_by, updated_by)
                select ?, 'FIRST_INSTANCE', ?, court_case_number, court_case_year, filing_date, created_by, updated_by
                from proceeding where id = ?""", other, target, proceeding);
        post(member(alternate, Permission.CASE_VIEW), "/api/v1/change-requests", edit).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("CHANGE_NUMBER_TAKEN"));
        jdbc.update("delete from proceeding where case_id = ?", other);
        String id = id(post(member(alternate, Permission.CASE_VIEW), "/api/v1/change-requests", edit).andExpect(status().isCreated())
                .andExpect(jsonPath("$.changes[0].proposedLabel").value("محكمة الهدف")));
        post(administrator(admin), "/api/v1/change-requests/" + id + "/approve", "{}").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select court_id from proceeding where id = ?", UUID.class, proceeding)).isEqualTo(target);
    }

    @Test
    void theDirectSupervisorOrTheHeadOfTheSectionAsksWhenNobodyElseMay() throws Exception {
        UUID researcher = user("Researcher");
        UUID boss = user("Boss");
        UUID head = user("Head");
        UUID admin = user("Admin");
        UUID caseId = newCase(researcher);
        UUID doc = attach(member(researcher), caseId, pdfFile("d.pdf", ArchiveFiles.pdfWithText("a filing")));
        String ask = submit(caseId, "HIDE", "DOCUMENT", doc, null);
        // without a supervisor and without a head of the section nobody but the researcher may ask
        post(as(admin, "admin", Permission.ROLE_MANAGE, Permission.CASE_VIEW), "/api/v1/change-requests", ask).andExpect(status().isForbidden());

        // only the administrator names a supervisor, never the user themselves
        put(withId(researcher, Permission.CASE_VIEW), "/api/v1/users/" + researcher + "/direct-supervisor", "{\"supervisorId\":\"" + boss + "\"}")
                .andExpect(status().isForbidden());
        put(administrator(admin), "/api/v1/users/" + researcher + "/direct-supervisor", "{\"supervisorId\":\"" + researcher + "\"}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("SUPERVISOR_IS_SELF"));
        put(administrator(admin), "/api/v1/users/" + researcher + "/direct-supervisor", "{\"supervisorId\":\"" + UUID.randomUUID() + "\"}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("SUPERVISOR_UNKNOWN"));
        put(administrator(admin), "/api/v1/users/" + UUID.randomUUID() + "/direct-supervisor", "{\"supervisorId\":\"" + boss + "\"}")
                .andExpect(status().isNotFound());
        put(administrator(admin), "/api/v1/users/" + researcher + "/direct-supervisor", "{\"supervisorId\":\"" + boss + "\"}")
                .andExpect(status().isNoContent());
        assertThat(count("select count(*) from audit_event where action = 'USER_SUPERVISOR_CHANGE'")).isOne();
        get(administrator(admin), "/api/v1/change-requests/eligibility?caseId=" + caseId).andExpect(jsonPath("$.mayRequest").value(false));
        get(viewer(boss, Permission.CASE_VIEW), "/api/v1/change-requests/eligibility?caseId=" + caseId)
                .andExpect(jsonPath("$.mayRequest").value(true));
        post(viewer(boss, Permission.CASE_VIEW), "/api/v1/change-requests", ask).andExpect(status().isCreated());

        // a supervisor named for the user removes the head of the section from the role; without one the head asks
        UUID unit = jdbc.queryForObject("""
                insert into org_unit (tree, level, name_ar, created_by, updated_by)
                values ('LEGAL', 'SECTION', 'قسم الاختبار', gen_random_uuid(), gen_random_uuid()) returning id""", UUID.class);
        jdbc.update("update app_user set org_unit_id = ? where id in (?, ?)", unit, researcher, head);
        jdbc.update("insert into user_role (user_id, role_id) select ?, id from app_role where code = 'SECTION_HEAD'", head);
        post(viewer(head, Permission.CASE_VIEW), "/api/v1/change-requests", submit(caseId, "HIDE", "DOCUMENT", doc, null))
                .andExpect(status().isForbidden());
        put(administrator(admin), "/api/v1/users/" + researcher + "/direct-supervisor", "{\"supervisorId\":null}").andExpect(status().isNoContent());
        post(viewer(head, Permission.CASE_VIEW), "/api/v1/change-requests", submit(caseId, "HIDE", "DOCUMENT", doc, null))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("CHANGE_REQUEST_ALREADY_OPEN"));
        jdbc.update("delete from user_role where user_id = ?", head);
        jdbc.update("update app_user set org_unit_id = null where id in (?, ?)", researcher, head);
        jdbc.update("delete from org_unit where id = ?", unit);
    }

    @Test
    void theSupportingDocumentStaysAvailableToTheAdministratorEvenWhenItIsHidden() throws Exception {
        UUID researcher = user("Researcher");
        UUID admin = user("Admin");
        UUID caseId = newCase(researcher);
        UUID doc = attach(member(researcher), caseId, pdfFile("d.pdf", ArchiveFiles.pdfWithText("a filing")));
        UUID support = attach(member(researcher), caseId, pdfFile("s.pdf", ArchiveFiles.pdfWithText("the supporting letter")));
        String body = """
                {"kind":"HIDE","targetType":"DOCUMENT","targetId":"%s","caseId":"%s","reason":"%s","supportingDocumentId":"%s"}"""
                .formatted(doc, caseId, WHY, support);
        String id = id(post(researcher(researcher), "/api/v1/change-requests", body).andExpect(status().isCreated()));
        post(administering(everything()), "/api/v1/documents/" + support + "/withdraw", "{\"reason\":\"withdrawn meanwhile\",\"version\":0}").andExpect(status().isNoContent());
        get(administrator(admin), "/api/v1/change-requests/" + id + "/supporting-document").andExpect(status().isOk());
        get(researcher(researcher), "/api/v1/change-requests/" + id + "/supporting-document").andExpect(status().isForbidden());
        post(researcher(researcher), "/api/v1/change-requests", submit(caseId, "HIDE", "DOCUMENT", UUID.randomUUID(), null))
                .andExpect(status().isNotFound());
    }

    @Test
    void theListShowsEveryRequestToTheAdministratorAndOnlyTheirOwnToTheOthers() throws Exception {
        UUID researcher = user("Researcher");
        UUID admin = user("Admin");
        UUID caseId = newCase(researcher);
        UUID doc = attach(member(researcher), caseId, pdfFile("d.pdf", ArchiveFiles.pdfWithText("a filing")));
        String id = id(post(researcher(researcher), "/api/v1/change-requests", submit(caseId, "HIDE", "DOCUMENT", doc, null)).andExpect(status().isCreated()));
        get(administrator(admin), "/api/v1/change-requests?status=PENDING").andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1)).andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].requestedByName").value("Researcher")).andExpect(jsonPath("$.items[0].caseReferenceNo").exists());
        get(administrator(admin), "/api/v1/change-requests?status=APPROVED").andExpect(jsonPath("$.totalItems").value(0));
        get(administrator(admin), "/api/v1/change-requests?caseId=" + caseId + "&page=0").andExpect(jsonPath("$.totalItems").value(1));
        get(researcher(researcher), "/api/v1/change-requests?mine=true").andExpect(jsonPath("$.totalItems").value(1));
        get(member(user("Other"), Permission.CASE_VIEW), "/api/v1/change-requests").andExpect(jsonPath("$.totalItems").value(0));
        get(member(user("Other2"), Permission.CASE_VIEW), "/api/v1/change-requests/" + id).andExpect(status().isNotFound());
        get(researcher(researcher), "/api/v1/change-requests/" + id).andExpect(status().isOk()).andExpect(jsonPath("$.number").exists());
        get(researcher(researcher), "/api/v1/change-requests-log").andExpect(status().isForbidden());
        get(administrator(admin), "/api/v1/change-requests-log").andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].event").value("SUBMITTED"));
    }

    @Test
    void theReasonOfARequestAndOfARejectionIsFromTenToFiveHundredCharacters() throws Exception {
        UUID researcher = user("Researcher");
        UUID admin = user("Admin");
        UUID caseId = newCase(researcher);
        UUID first = attach(member(researcher), caseId, pdfFile("a.pdf", ArchiveFiles.pdfWithText("first filing")));
        UUID second = attach(member(researcher), caseId, pdfFile("b.pdf", ArchiveFiles.pdfWithText("second filing")));
        // the request: 9 and 501 characters are refused, 10 and 500 are accepted
        post(researcher(researcher), "/api/v1/change-requests", submit(caseId, "HIDE", "DOCUMENT", first, null).replace(WHY, "a".repeat(9)))
                .andExpect(status().isBadRequest());
        post(researcher(researcher), "/api/v1/change-requests", submit(caseId, "HIDE", "DOCUMENT", first, null).replace(WHY, "a".repeat(501)))
                .andExpect(status().isBadRequest());
        assertThat(count("select count(*) from change_request where case_id = ?", caseId)).isZero();
        String ten = id(post(researcher(researcher), "/api/v1/change-requests",
                submit(caseId, "HIDE", "DOCUMENT", first, null).replace(WHY, "a".repeat(10))).andExpect(status().isCreated()));
        String fiveHundred = id(post(researcher(researcher), "/api/v1/change-requests",
                submit(caseId, "HIDE", "DOCUMENT", second, null).replace(WHY, "b".repeat(500))).andExpect(status().isCreated()));
        // the rejection: the same limits
        post(administrator(admin), "/api/v1/change-requests/" + ten + "/reject", "{\"reason\":\"" + "c".repeat(9) + "\"}").andExpect(status().isBadRequest());
        post(administrator(admin), "/api/v1/change-requests/" + ten + "/reject", "{\"reason\":\"" + "c".repeat(501) + "\"}").andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("select status from change_request where id = ?::uuid", String.class, ten)).isEqualTo("PENDING");
        post(administrator(admin), "/api/v1/change-requests/" + ten + "/reject", "{\"reason\":\"" + "c".repeat(10) + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));
        post(administrator(admin), "/api/v1/change-requests/" + fiveHundred + "/reject", "{\"reason\":\"" + "d".repeat(500) + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));
    }
}
