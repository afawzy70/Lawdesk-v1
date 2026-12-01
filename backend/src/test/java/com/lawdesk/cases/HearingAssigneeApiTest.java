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

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.lawdesk.security.Permission;

/** LD-069: an assistant's change of a hearing's responsible member waits for the head of the department. */
@SpringBootTest
@AutoConfigureMockMvc
class HearingAssigneeApiTest extends GovernmentIntakeTestSupport {

    private static final Permission[] WORKER = {Permission.CASE_VIEW, Permission.HEARING_VIEW, Permission.HEARING_MANAGE};

    private UUID primary;
    private UUID helper;
    private UUID colleague;
    private UUID head;
    private UUID unit;
    private UUID caseId;
    private UUID proceeding;

    @BeforeEach
    void aCaseWithAnAssistant() throws Exception {
        primary = member("Primary Member");
        helper = member("Helper Member");
        colleague = member("Colleague Member");
        head = member("Section Head", "SECTION_HEAD", true);
        unit = jdbc.queryForObject("""
                insert into org_unit (tree, level, name_ar, created_by, updated_by)
                values ('LEGAL', 'SECTOR', 'SYNTH-DOC hearings', gen_random_uuid(), gen_random_uuid()) returning id""", UUID.class);
        jdbc.update("update app_user set org_unit_id = ? where id = ?", unit, head);
        caseId = registered(registrar(primary), intake(firstInstanceCourt(), primary, ""));
        proceeding = jdbc.queryForObject("select id from proceeding where case_id = ?", UUID.class, caseId);
        jdbc.update("insert into case_assignment (case_id, member_id, role, started_at, started_by)"
                + " values (?, ?, 'ASSISTANT', now(), ?)", caseId, helper, primary);
    }

    @AfterEach
    void removeUnit() {
        jdbc.update("update app_user set org_unit_id = null where org_unit_id = ?", unit);
    }

    private RequestPostProcessor assistant() {
        return scoped(helper, "assistant", List.of(), WORKER);
    }

    /** The primary member, holding the permission that distributes work. */
    private RequestPostProcessor supervisor() {
        return as(primary, "supervisor", Permission.CASE_VIEW, Permission.HEARING_VIEW, Permission.ASSIGN_CASE);
    }

    private ResultActions send(RequestPostProcessor user, String url, String json) throws Exception {
        return mvc.perform(post(url).with(user).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private UUID schedule(String date, UUID responsible) throws Exception {
        send(assistant(), "/api/v1/proceedings/" + proceeding + "/hearings",
                "{\"hearingDate\":\"%s\",\"purpose\":\"PLEADING\",\"responsibleMemberId\":%s}".formatted(date, quoted(responsible)))
                .andExpect(status().isCreated());
        return jdbc.queryForObject("select id from hearing where case_id = ? and hearing_date = ?::date", UUID.class, caseId, date);
    }

    private static String quoted(UUID id) {
        return id == null ? "null" : "\"" + id + "\"";
    }

    private ResultActions reassign(RequestPostProcessor user, UUID hearing, UUID member) throws Exception {
        return send(user, "/api/v1/hearings/" + hearing + "/reassign", "{\"memberId\":\"%s\"}".formatted(member));
    }

    private ResultActions change(UUID hearing, UUID responsible, String notes) throws Exception {
        long version = jdbc.queryForObject("select version from hearing where id = ?", Long.class, hearing);
        return mvc.perform(put("/api/v1/hearings/" + hearing).with(assistant()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"hearingDate\":\"2026-12-15\",\"purpose\":\"PLEADING\",\"notes\":\"%s\",\"responsibleMemberId\":%s,\"version\":%d}"
                        .formatted(notes, quoted(responsible), version)));
    }

    private ResultActions decide(RequestPostProcessor user, UUID request, boolean approve) throws Exception {
        return send(user, "/api/v1/hearings/assignee-requests/" + request + "/decision", "{\"approve\":" + approve + "}");
    }

    private UUID responsible(UUID hearing) {
        return jdbc.queryForObject("select responsible_member_id from hearing where id = ?", UUID.class, hearing);
    }

    private UUID openRequest(UUID hearing) {
        return jdbc.queryForObject("select id from hearing_assignee_request where hearing_id = ? and decision is null",
                UUID.class, hearing);
    }

    private List<String> decisions() {
        return jdbc.queryForList("select coalesce(decision, 'OPEN') from hearing_assignee_request order by requested_at",
                String.class);
    }

    private List<UUID> told(String type) {
        return jdbc.queryForList("select user_id from notification where type = ? and case_id = ?", UUID.class, type, caseId);
    }

    @Test
    void theHearingKeepsItsMemberUntilTheHeadApproves() throws Exception {
        UUID hearing = schedule("2026-12-15", helper);
        assertThat(responsible(hearing)).as("nobody was responsible: taking it needs nobody").isEqualTo(helper);

        reassign(assistant(), hearing, colleague).andExpect(status().isOk())
                .andExpect(jsonPath("$.responsibleMemberId").value(helper.toString()))
                .andExpect(jsonPath("$.pendingResponsibleMemberName").value("Colleague Member"));
        // Asking again for the same member adds nothing.
        reassign(assistant(), hearing, colleague).andExpect(status().isOk());
        assertThat(decisions()).containsExactly("OPEN");
        assertThat(responsible(hearing)).isEqualTo(helper);
        assertThat(told("HEARING_ASSIGNEE_REQUESTED")).containsExactly(head);

        mvc.perform(get("/api/v1/hearings/assignee-requests?caseId=" + caseId).with(supervisor()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].currentMemberName").value("Helper Member"))
                .andExpect(jsonPath("$[0].requestedMemberName").value("Colleague Member"))
                .andExpect(jsonPath("$[0].ownRequest").value(false));
        UUID request = openRequest(hearing);
        decide(assistant(), request, true).andExpect(status().isForbidden());

        decide(supervisor(), request, true).andExpect(status().isNoContent());

        assertThat(responsible(hearing)).isEqualTo(colleague);
        assertThat(decisions()).containsExactly("APPROVED");
        assertThat(told("HEARING_ASSIGNEE_DECIDED")).containsExactly(helper);
        decide(supervisor(), request, false).andExpect(status().isNotFound());
        assertThatThrownBy(() -> jdbc.update("delete from hearing_assignee_request")).hasMessageContaining("not deleted");
        assertThatThrownBy(() -> jdbc.update("update hearing_assignee_request set decision = 'REJECTED'"))
                .hasMessageContaining("once");
    }

    @Test
    void aRejectedRequestChangesNothingAndNobodyDecidesTheirOwn() throws Exception {
        UUID hearing = schedule("2026-12-15", colleague);
        assertThat(responsible(hearing)).isNull();
        UUID request = openRequest(hearing);
        // The one who asked has since become able to decide: still not their own.
        decide(as(helper, "promoted", Permission.CASE_VIEW, Permission.ASSIGN_CASE, Permission.CASE_EDIT_IN_SCOPE), request, true)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.rule").value("HEARING_ASSIGNEE_OWN_REQUEST"));

        decide(supervisor(), request, false).andExpect(status().isNoContent());

        assertThat(responsible(hearing)).isNull();
        assertThat(decisions()).containsExactly("REJECTED");
    }

    @Test
    void editingAsksOnlyWhenTheMemberChangesAndALaterChangeOvertakesTheRequest() throws Exception {
        UUID hearing = schedule("2026-12-15", helper);
        change(hearing, helper, "room 3").andExpect(status().isOk());
        assertThat(decisions()).isEmpty();
        change(hearing, null, "room 3").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.rule").value("HEARING_ASSIGNEE_REQUIRED"));

        change(hearing, colleague, "room 4").andExpect(status().isOk())
                .andExpect(jsonPath("$.notes").value("room 4"))
                .andExpect(jsonPath("$.responsibleMemberId").value(helper.toString()));
        change(hearing, primary, "room 4").andExpect(status().isOk());
        assertThat(decisions()).containsExactly("LAPSED", "OPEN");

        // A member of the case acts directly, and what was waiting is overtaken.
        reassign(as(primary, "member", WORKER), hearing, colleague).andExpect(status().isOk());
        assertThat(responsible(hearing)).isEqualTo(colleague);
        assertThat(decisions()).containsExactly("LAPSED", "LAPSED");
    }

    @Test
    void aRecordedResultEndsWhatWasWaiting() throws Exception {
        UUID hearing = schedule("2026-12-15", helper);
        reassign(assistant(), hearing, colleague).andExpect(status().isOk());

        send(assistant(), "/api/v1/hearings/" + hearing + "/result", "{\"status\":\"CANCELLED\",\"version\":0}")
                .andExpect(status().isOk());

        assertThat(decisions()).containsExactly("LAPSED");
        mvc.perform(get("/api/v1/hearings/assignee-requests").with(supervisor())).andExpect(jsonPath("$.length()").value(0));
    }
}
