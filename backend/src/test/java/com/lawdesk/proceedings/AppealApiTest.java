package com.lawdesk.proceedings;

import static com.lawdesk.security.TestActors.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;
import com.lawdesk.security.Permission;

/**
 * LD-062 (program document sections 2, 3 and 6): the authority's decision with its approver, an independent appeal per party
 * with its own next-level proceeding, the statuses they give, and no finality anywhere.
 */
class AppealApiTest extends JudicialApiTestSupport {

    private static final Permission[] FILER = {Permission.JUDGMENT_MANAGE, Permission.PROCEEDING_MANAGE, Permission.DOCUMENT_VIEW};

    @AfterEach
    void removePostJudgmentRecords() {
        jdbc.execute("truncate judgment_appeal_document, judgment_appeal, judgment_appeal_decision, judgment_status_history,"
                + " judgment_party_deadline, judgment_litigant, judgment_procedural");
        // The synthetic documents of this class must not be counted by other tests; deleting one needs the purge switch.
        jdbc.execute("do $$ begin perform set_config('lawdesk.archive_purge', 'on', true);"
                + " delete from case_document where sha256 = repeat('a', 64); end $$");
    }

    private record Judged(UUID caseId, UUID proceeding, UUID judgment, UUID appealCourt, String suffix) {
    }

    private Judged judged(String suffix, String outcome, String... opponents) throws Exception {
        UUID caseId = createCase("Appeals " + suffix);
        for (String name : opponents) {
            UUID party = jdbc.queryForObject("insert into party (kind, name, created_by, updated_by) values ('PERSON', ?, ?, ?) returning id",
                    UUID.class, name, CLERK, CLERK);
            jdbc.update("insert into case_party (case_id, party_id, role, created_by) values (?, ?, 'OPPONENT', ?)", caseId, party, CLERK);
        }
        UUID court = createCourt("FI-AP" + suffix, "FIRST_INSTANCE");
        UUID appealCourt = createCourt("AP-AP" + suffix, "APPEAL");
        UUID proceeding = recordProceeding(caseId, proceeding("FIRST_INSTANCE", court, "7" + suffix, 2025, "2025-01-10", null));
        String body = mvc.perform(postJudgment(proceeding, judgment("2025-04-20", outcome, null, false)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID judgment = UUID.fromString(JsonPath.read(body, "$.id"));
        mvc.perform(post(url(judgment)).with(as(CLERK, "clerk", Permission.JUDGMENT_MANAGE)).with(csrf())).andExpect(status().isCreated());
        return new Judged(caseId, proceeding, judgment, appealCourt, suffix);
    }

    private static String url(UUID judgment) {
        return "/api/v1/judgments/" + judgment + "/post-judgment";
    }

    private ResultActions send(String path, String json, Permission... permissions) throws Exception {
        return mvc.perform(post(path).with(as(CLERK, "clerk", permissions)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private ResultActions decide(Judged judged, String decision, String reason, String approver) throws Exception {
        return send(url(judged.judgment()) + "/decisions", "{\"decision\":\"%s\",\"reason\":%s,\"approverName\":%s,\"decidedOn\":\"2025-04-25\"}"
                .formatted(decision, quote(reason), quote(approver)), Permission.JUDGMENT_MANAGE);
    }

    private ResultActions file(Judged judged, UUID litigant, String number) throws Exception {
        return send(url(judged.judgment()) + "/appeals", """
                {"litigantId":"%s","courtId":"%s","courtCaseNumber":"%s","courtCaseYear":2025,"filedOn":"2025-05-01"}"""
                .formatted(litigant, judged.appealCourt(), number), FILER);
    }

    private UUID citra(Judged judged) {
        return jdbc.queryForObject("select id from judgment_litigant where judgment_id = ? and kind = 'CITRA'", UUID.class, judged.judgment());
    }

    private List<UUID> opponents(Judged judged) {
        return jdbc.queryForList("select id from judgment_litigant where judgment_id = ? and kind = 'OPPOSING' order by label", UUID.class,
                judged.judgment());
    }

    @Test
    void aDecisionNotToAppealNeedsItsReasonAndApproverAndMakesNothingFinal() throws Exception {
        Judged judged = judged("1", "AGAINST", "خصم");

        decide(judged, "NOT_APPEAL", "no ground", null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("DECISION_DETAILS_REQUIRED"));
        decide(judged, "NOT_APPEAL", "لا وجه للطعن", "مدير الإدارة").andExpect(status().isOk())
                .andExpect(jsonPath("$.citraDecision").value("NOT_APPEAL"))
                .andExpect(jsonPath("$.proceduralStatus").value("PREPARING_APPEAL"))
                .andExpect(jsonPath("$.judicialStatus").doesNotExist())
                .andExpect(jsonPath("$.decisions[0].approverName").value("مدير الإدارة"))
                .andExpect(jsonPath("$.litigants[1].position").value("UNRESOLVED"));
        file(judged, citra(judged), "101").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("NON_APPEAL_RECORDED"));
        // the opponent may still appeal, and a later decision replaces the current one without removing it
        file(judged, opponents(judged).getFirst(), "102").andExpect(status().isOk())
                .andExpect(jsonPath("$.citraDecision").value("NOT_APPEAL"))
                .andExpect(jsonPath("$.proceduralStatus").value("UNDER_APPEAL"))
                .andExpect(jsonPath("$.appeals[0].citraCapacity").value("RESPONDENT"));
        decide(judged, "APPEAL", null, null).andExpect(status().isOk()).andExpect(jsonPath("$.decisions.length()").value(2));
        assertThat(jdbc.queryForObject("select final from judgment where id = ?", Boolean.class, judged.judgment())).isFalse();
        assertThatThrownBy(() -> jdbc.update("delete from judgment_appeal_decision")).hasMessageContaining("append-only");
    }

    @Test
    void bothSidesAppealIndependentlyEachWithItsOwnProceedingAndCapacity() throws Exception {
        Judged judged = judged("2", "PARTIAL", "خصم أ", "خصم ب");

        file(judged, citra(judged), "201").andExpect(status().isOk())
                .andExpect(jsonPath("$.citraDecision").value("APPEAL"))
                .andExpect(jsonPath("$.judicialStatus").value("APPEAL_FILED"))
                .andExpect(jsonPath("$.appeals[0].citraCapacity").value("APPELLANT"));
        file(judged, opponents(judged).getFirst(), "202").andExpect(status().isOk())
                .andExpect(jsonPath("$.appeals.length()").value(2))
                .andExpect(jsonPath("$.appeals[1].citraCapacity").value("RESPONDENT"))
                .andExpect(jsonPath("$.litigants[1].position").value("APPEALED"))
                .andExpect(jsonPath("$.litigants[2].position").value("UNRESOLVED"));
        file(judged, citra(judged), "203").andExpect(status().isConflict());
        file(judged, opponents(judged).get(1), "201").andExpect(status().isConflict());
        decide(judged, "NOT_APPEAL", "x", "y").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("APPEAL_ALREADY_FILED"));

        assertThat(jdbc.queryForList("select stage from proceeding where parent_proceeding_id = ?", String.class, judged.proceeding()))
                .containsExactly("APPEAL", "APPEAL");
        assertThat(jdbc.queryForList("select to_status from judgment_status_history where judgment_id = ? order by id", String.class,
                judged.judgment())).containsExactly("PREPARING_APPEAL", "UNDER_APPEAL");
        assertThat(jdbc.queryForObject("select count(*) from audit_event where action = 'POSTJ_STATUS_CHANGE' and target_id = ?",
                Integer.class, judged.judgment().toString())).isOne();
    }

    @Test
    void anExistingNextLevelProceedingIsLinkedAndAVoidedFilingRestoresTheStatus() throws Exception {
        Judged judged = judged("3", "IN_FAVOUR", "خصم");
        UUID child = recordProceeding(judged.caseId(),
                proceeding("APPEAL", judged.appealCourt(), "301", 2025, "2025-05-03", judged.proceeding()));
        UUID opponent = opponents(judged).getFirst();

        String body = send(url(judged.judgment()) + "/appeals",
                "{\"litigantId\":\"%s\",\"existingProceedingId\":\"%s\"}".formatted(opponent, child), Permission.JUDGMENT_MANAGE)
                .andExpect(status().isOk()).andExpect(jsonPath("$.appeals[0].filedOn").value("2025-05-03"))
                .andExpect(jsonPath("$.linkable.length()").value(0)).andReturn().getResponse().getContentAsString();
        String appeal = JsonPath.read(body, "$.appeals[0].id");
        send(url(judged.judgment()) + "/appeals/" + appeal + "/void", "{\"reason\":\"wrong party\",\"version\":0}",
                Permission.JUDGMENT_MANAGE).andExpect(status().isOk())
                .andExpect(jsonPath("$.proceduralStatus").value("AWAITING_APPEAL_PERIOD"))
                .andExpect(jsonPath("$.judicialStatus").doesNotExist())
                .andExpect(jsonPath("$.litigants[1].position").value("UNRESOLVED"))
                .andExpect(jsonPath("$.appeals[0].status").value("VOID"))
                .andExpect(jsonPath("$.linkable[0].proceedingId").value(child.toString()));
        // the first-instance proceeding is not a next-level proceeding of itself
        send(url(judged.judgment()) + "/appeals",
                "{\"litigantId\":\"%s\",\"existingProceedingId\":\"%s\"}".formatted(opponent, judged.proceeding()),
                Permission.JUDGMENT_MANAGE).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("NOT_A_LINKABLE_PROCEEDING"));
        assertThatThrownBy(() -> jdbc.update("delete from judgment_appeal")).hasMessageContaining("not deleted");
    }

    @Test
    void aNewProceedingNeedsItsFieldsAndThePermissionAndRefusalsWriteNothing() throws Exception {
        Judged judged = judged("4", "AGAINST");
        int proceedings = rows("proceeding");

        send(url(judged.judgment()) + "/appeals", "{\"litigantId\":\"%s\"}".formatted(citra(judged)), FILER)
                .andExpect(status().isBadRequest());
        send(url(judged.judgment()) + "/appeals", """
                {"litigantId":"%s","courtId":"%s","courtCaseNumber":"401","courtCaseYear":2025,"filedOn":"2025-05-01"}"""
                .formatted(citra(judged), judged.appealCourt()), Permission.JUDGMENT_MANAGE).andExpect(status().isForbidden());
        send(url(judged.judgment()) + "/appeals", """
                {"litigantId":"%s","courtId":"%s","courtCaseNumber":"401","courtCaseYear":2025,"filedOn":"2025-04-01"}"""
                .formatted(citra(judged), judged.appealCourt()), FILER).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("FILED_BEFORE_PARENT_JUDGMENT"));

        assertThat(rows("proceeding")).isEqualTo(proceedings);
        assertThat(rows("judgment_appeal")).isZero();
    }

    @Test
    void onlyACurrentDocumentOfTheCaseIsLinkedToAnAppealAndItIsNotPurgedWhileLinked() throws Exception {
        Judged judged = judged("5", "AGAINST");
        String body = file(judged, citra(judged), "501").andReturn().getResponse().getContentAsString();
        String documents = url(judged.judgment()) + "/appeals/" + JsonPath.<String>read(body, "$.appeals[0].id") + "/documents";
        UUID own = document(judged.caseId(), "صحيفة الاستئناف");
        UUID other = document(createCase("Other case"), "other");

        send(documents, "{\"documentId\":\"%s\"}".formatted(other), FILER).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("DOCUMENT_NOT_IN_CASE"));
        send(documents, "{\"documentId\":\"%s\"}".formatted(own), Permission.JUDGMENT_MANAGE).andExpect(status().isForbidden());
        send(documents, "{\"documentId\":\"%s\"}".formatted(own), FILER).andExpect(status().isOk())
                .andExpect(jsonPath("$.appeals[0].documents[0].title").value("صحيفة الاستئناف"));
        send(documents, "{\"documentId\":\"%s\"}".formatted(own), FILER).andExpect(status().isConflict());
        assertThatThrownBy(() -> jdbc.update("delete from case_document where id = ?", own)).isInstanceOf(Exception.class);
        mvc.perform(delete(documents + "/" + own).with(as(CLERK, "clerk", FILER)).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.appeals[0].documents.length()").value(0));
    }

    @Test
    void theDatabaseRefusesAPeriodStartBeforeTheJudgment() throws Exception {
        Judged judged = judged("6", "AGAINST");
        assertThatThrownBy(() -> jdbc.update("insert into judgment_party_deadline (judgment_id, case_id, litigant_id, appeal_type,"
                        + " start_on, start_basis, created_by, updated_by) values (?, ?, ?, 'APPEAL', date '2025-04-19', 'NOTIFICATION', ?, ?)",
                judged.judgment(), judged.caseId(), citra(judged), CLERK, CLERK)).hasMessageContaining("contradicts the judgment date");
    }

    private UUID document(UUID caseId, String title) {
        return jdbc.queryForObject("insert into case_document (case_id, title, file_name, media_type, size_bytes, sha256, created_by)"
                + " values (?, ?, 'a.pdf', 'application/pdf', 1, ?, ?) returning id", UUID.class, caseId, title, "a".repeat(64), CLERK);
    }
}
