package com.lawdesk.cases;

import static com.lawdesk.security.TestActors.as;
import static com.lawdesk.security.TestActors.scoped;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.jayway.jsonpath.JsonPath;
import com.lawdesk.followup.FollowUpRun;
import com.lawdesk.security.Permission;

/** LD-068: sending a case for review, approving or returning it, who is told, and the late alert. */
@SpringBootTest(properties = "lawdesk.followup.schedule-enabled=false")
@AutoConfigureMockMvc
class CaseReviewApiTest extends GovernmentIntakeTestSupport {

    @Autowired
    private FollowUpRun followUp;

    private UUID primary;
    private UUID head;
    private UUID manager;
    private UUID unit;
    private UUID caseId;

    @BeforeEach
    void aRegisteredCase() throws Exception {
        primary = member("Primary Member");
        manager = member("Legal Manager", "LEGAL_MANAGER", true);
        head = member("Section Head", "SECTION_HEAD", true);
        // A head of a top-level unit covers a case no unit owns yet (the existing scope rule).
        unit = jdbc.queryForObject("""
                insert into org_unit (tree, level, name_ar, created_by, updated_by)
                values ('LEGAL', 'SECTOR', 'SYNTH-DOC review', gen_random_uuid(), gen_random_uuid()) returning id""", UUID.class);
        jdbc.update("update app_user set org_unit_id = ? where id = ?", unit, head);
        caseId = registered(registrar(primary), intake(firstInstanceCourt(), primary, ""));
    }

    @AfterEach
    void removeReviewData() {
        jdbc.update("delete from case_review_setting");
        jdbc.update("update app_user set org_unit_id = null where org_unit_id = ?", unit);
    }

    private static RequestPostProcessor reviewer(UUID id) {
        return as(id, "reviewer", Permission.CASE_VIEW, Permission.CASE_REVIEW);
    }

    private String url(String suffix) {
        return "/api/v1/cases/" + caseId + "/review" + suffix;
    }

    private ResultActions send(RequestPostProcessor user, String suffix, String json) throws Exception {
        return mvc.perform(post(url(suffix)).with(user).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions decide(RequestPostProcessor user, String decision, String importance, String note) throws Exception {
        return send(user, "/decisions", "{\"submissionId\":\"%s\",\"decision\":\"%s\",\"importance\":%s,\"note\":%s}"
                .formatted(submission(), decision, importance == null ? "null" : "\"" + importance + "\"",
                        note == null ? "null" : "\"" + note + "\""));
    }

    private UUID submission() {
        return jdbc.queryForObject("select id from case_review where case_id = ? and action = 'SUBMITTED' order by seq desc limit 1",
                UUID.class, caseId);
    }

    private List<UUID> told(String type) {
        return jdbc.queryForList("select user_id from notification where type = ? and case_id = ?", UUID.class, type, caseId);
    }

    @Test
    void aRegisteredCaseWaitsAndItsReviewersAreTold() throws Exception {
        mvc.perform(get(url("")).with(reviewer(manager))).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PENDING"))
                .andExpect(jsonPath("$.canDecide").value(true))
                .andExpect(jsonPath("$.ownSubmission").value(false))
                .andExpect(jsonPath("$.history.length()").value(1));
        assertThat(told("CASE_REVIEW_REQUESTED")).containsExactlyInAnyOrder(manager, head);
        mvc.perform(get("/api/v1/case-reviews").with(reviewer(manager))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].caseId").value(caseId.toString()));
        // The list shows only what the user may see.
        mvc.perform(get("/api/v1/case-reviews").with(scoped(UUID.randomUUID(), "outsider", List.of(), Permission.CASE_VIEW)))
                .andExpect(jsonPath("$.totalItems").value(0));
    }

    @Test
    void returningNeedsWhatIsMissingAndApprovalSetsTheImportanceAndKeepsTheHistory() throws Exception {
        String before = jdbc.queryForObject("select status from legal_case where id = ?", String.class, caseId);
        decide(reviewer(manager), "RETURN", null, "  ").andExpect(status().isBadRequest());
        decide(reviewer(manager), "RETURN", null, "Claim sheet missing").andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("RETURNED"));
        assertThat(told("CASE_RETURNED")).contains(primary).doesNotContain(manager);
        mvc.perform(get("/api/v1/case-reviews?state=RETURNED").with(reviewer(manager)))
                .andExpect(jsonPath("$.totalItems").value(1));
        // Nothing to decide until it is sent again.
        decide(reviewer(manager), "APPROVE", "HIGH", null).andExpect(status().isUnprocessableEntity());

        RequestPostProcessor member = scoped(primary, "member", List.of(), Permission.CASE_VIEW, Permission.CASE_EDIT);
        mvc.perform(get(url("")).with(member)).andExpect(jsonPath("$.canSubmit").value(true));
        send(member, "/submissions", "{\"note\":\"Added\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PENDING"));
        send(member, "/submissions", "{}").andExpect(status().isUnprocessableEntity());

        decide(reviewer(manager), "APPROVE", null, null).andExpect(status().isBadRequest());
        decide(reviewer(manager), "APPROVE", "HIGH", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPROVED"))
                .andExpect(jsonPath("$.importance").value("HIGH"))
                .andExpect(jsonPath("$.history.length()").value(4));

        assertThat(jdbc.queryForMap("select importance, status from legal_case where id = ?", caseId))
                .containsEntry("importance", "HIGH").containsEntry("status", before);
        send(member, "/submissions", "{}").andExpect(status().isUnprocessableEntity());
        assertThat(count("select count(*) from audit_event where action = 'CASE_REVIEW' and target_id = ?", caseId.toString()))
                .isEqualTo(4);
        assertThatThrownBy(() -> jdbc.update("delete from case_review")).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("update case_review set note = 'x'")).hasMessageContaining("append-only");
    }

    @Test
    void whoSentItDoesNotApproveItAndOnlyAReviewerOfTheCaseDecides() throws Exception {
        // The primary registered it: even with the permission they may return it but not approve it.
        decide(reviewer(primary), "APPROVE", "LOW", null).andExpect(status().isUnprocessableEntity());
        mvc.perform(get(url("")).with(reviewer(primary))).andExpect(jsonPath("$.ownSubmission").value(true));
        // Changing a case is not reviewing it.
        decide(as(manager, "editor", Permission.CASE_VIEW, Permission.CASE_EDIT), "APPROVE", "LOW", null)
                .andExpect(status().isForbidden());
        // The permission without the right to change this case.
        decide(scoped(manager, "viewer", List.of("ALL"), Permission.CASE_VIEW, Permission.CASE_REVIEW), "APPROVE", "LOW", null)
                .andExpect(status().isForbidden());
        send(reviewer(manager), "/decisions",
                "{\"submissionId\":\"%s\",\"decision\":\"APPROVE\",\"importance\":\"LOW\"}".formatted(UUID.randomUUID()))
                .andExpect(status().isConflict());
        assertThat(count("select count(*) from case_review where case_id = ?", caseId)).isEqualTo(1);
    }

    @Test
    void aClosedCaseIsNotReviewedAndLeavesTheList() throws Exception {
        jdbc.update("update legal_case set status = 'CLOSED' where id = ?", caseId);

        decide(reviewer(manager), "APPROVE", "LOW", null).andExpect(status().is4xxClientError());
        mvc.perform(get("/api/v1/case-reviews").with(reviewer(manager))).andExpect(jsonPath("$.totalItems").value(0));
    }

    @Test
    void theLateAlertWaitsForAPeriodSomebodySetAndIsSentOnce() throws Exception {
        jdbc.execute("alter table case_review disable trigger case_review_no_change");
        jdbc.update("update case_review set acted_at = now() - interval '5 days' where case_id = ?", caseId);
        jdbc.execute("alter table case_review enable trigger case_review_no_change");

        followUp.run();
        assertThat(told("CASE_REVIEW_LATE")).isEmpty();

        RequestPostProcessor administration = as(manager, "manager", Permission.CASE_REVIEW);
        mvc.perform(put("/api/v1/case-reviews/settings").with(as(head, "head", Permission.CASE_REVIEW)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"lateAfterDays\":3}")).andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/case-reviews/settings").with(administration).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"lateAfterDays\":0}")).andExpect(status().isBadRequest());
        mvc.perform(put("/api/v1/case-reviews/settings").with(administration).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"lateAfterDays\":3}")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/case-reviews/settings").with(administration))
                .andExpect(jsonPath("$.lateAfterDays").value(3));

        followUp.run();
        followUp.run();

        assertThat(told("CASE_REVIEW_LATE")).containsExactlyInAnyOrder(manager, head);
    }

    @Test
    void reviewersHearOfAComingHearingUntilTheCaseIsApproved() throws Exception {
        UUID proceeding = jdbc.queryForObject("select id from proceeding where case_id = ?", UUID.class, caseId);
        String tomorrow = LocalDate.now(ZoneId.of("Asia/Kuwait")).plusDays(1).toString();
        String body = mvc.perform(post("/api/v1/proceedings/" + proceeding + "/hearings")
                        .with(as(primary, "member", Permission.HEARING_MANAGE, Permission.HEARING_VIEW, Permission.CASE_VIEW))
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"hearingDate\":\"%s\",\"purpose\":\"PLEADING\"}".formatted(tomorrow)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(body, "$.id")).isNotBlank();

        followUp.run();

        assertThat(told("HEARING_UPCOMING")).contains(manager, head);

        decide(reviewer(manager), "APPROVE", "NORMAL", null).andExpect(status().isOk());
        jdbc.update("delete from notification where case_id = ?", caseId);
        followUp.run();

        assertThat(told("HEARING_UPCOMING")).doesNotContain(manager, head);
    }
}
