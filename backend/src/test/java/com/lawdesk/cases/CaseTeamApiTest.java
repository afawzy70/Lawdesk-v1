package com.lawdesk.cases;

import static com.lawdesk.security.TestActors.as;
import static com.lawdesk.security.TestActors.scoped;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.lawdesk.security.Permission;

/** LD-067: further members of a case, what each role may do, and the history of every assignment. */
@SpringBootTest
@AutoConfigureMockMvc
class CaseTeamApiTest extends GovernmentIntakeTestSupport {

    private static final Permission[] WORKER = {Permission.CASE_VIEW, Permission.CASE_EDIT, Permission.PARTY_MANAGE,
        Permission.HEARING_VIEW, Permission.HEARING_MANAGE, Permission.TASK_VIEW, Permission.TASK_MANAGE,
        Permission.DOCUMENT_VIEW, Permission.DOCUMENT_MANAGE};

    private UUID primary;
    private UUID helper;
    private UUID colleague;
    private UUID caseId;
    private UUID proceeding;

    @BeforeEach
    void aRegisteredCase() throws Exception {
        primary = member("Primary Member");
        helper = member("Helper Member");
        colleague = member("Colleague Member");
        caseId = registered(registrar(primary), intake(firstInstanceCourt(), primary, ""));
        proceeding = jdbc.queryForObject("select id from proceeding where case_id = ?", UUID.class, caseId);
    }

    private RequestPostProcessor supervisor() {
        return as(primary, "supervisor", Permission.CASE_VIEW, Permission.ASSIGN_CASE);
    }

    /** No department scope at all: only the assignment can open the case. */
    private static RequestPostProcessor only(UUID user) {
        return scoped(user, "member", List.of(), WORKER);
    }

    private String assignments() {
        return "/api/v1/cases/" + caseId + "/assignments";
    }

    private ResultActions add(UUID member, String role) throws Exception {
        return mvc.perform(post(assignments()).with(supervisor()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"memberId\":\"%s\",\"role\":\"%s\"}".formatted(member, role)));
    }

    private UUID open(UUID member) {
        return jdbc.queryForObject("select id from case_assignment where case_id = ? and member_id = ? and ended_at is null",
                UUID.class, caseId, member);
    }

    private ResultActions send(RequestPostProcessor user, String url, String json) throws Exception {
        return mvc.perform(post(url).with(user).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions schedule(UUID user, String date) throws Exception {
        return send(only(user), "/api/v1/proceedings/" + proceeding + "/hearings",
                "{\"hearingDate\":\"%s\",\"purpose\":\"PLEADING\",\"responsibleMemberId\":\"%s\"}".formatted(date, user));
    }

    private ResultActions task(UUID by, UUID assignee) throws Exception {
        return send(only(by), "/api/v1/tasks", "{\"title\":\"Draft\",\"caseId\":\"%s\",\"assigneeId\":\"%s\"}"
                .formatted(caseId, assignee));
    }

    @Test
    void anAssistantWorksOnTheCaseButDoesNotChangeItAndLosesItWhenTheAssignmentEnds() throws Exception {
        mvc.perform(getCase(only(helper), caseId)).andExpect(status().isNotFound());

        add(helper, "ASSISTANT").andExpect(status().isCreated());

        mvc.perform(getCase(only(helper), caseId)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/cases").with(only(helper))).andExpect(jsonPath("$.totalItems").value(1));
        mvc.perform(putCase(only(helper), caseId, "{\"title\":\"X\",\"caseType\":\"COMMERCIAL\",\"openedOn\":\"2026-01-10\",\"version\":0}"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/cases/" + caseId + "/parties/" + UUID.randomUUID()).param("reason", "entered by mistake").with(com.lawdesk.security.TestActors.administering(only(helper))).with(csrf()))
                .andExpect(status().isForbidden());
        schedule(helper, "2026-12-15").andExpect(status().isCreated());
        mvc.perform(multipart("/api/v1/cases/" + caseId + "/documents")
                        .file(new MockMultipartFile("file", "note.pdf", "application/pdf", "%PDF-1.4\n%%EOF".getBytes()))
                        .with(only(helper)).with(csrf()))
                .andExpect(status().isCreated());
        task(helper, helper).andExpect(status().isCreated());
        // Handing work to someone else is not assisting.
        task(helper, colleague).andExpect(status().isForbidden());
        UUID hearing = jdbc.queryForObject("select id from hearing where case_id = ?", UUID.class, caseId);
        // LD-069: handing it to someone else only asks the head of the department; nothing moves yet.
        send(only(helper), "/api/v1/hearings/" + hearing + "/reassign", "{\"memberId\":\"%s\"}".formatted(colleague))
                .andExpect(status().isOk()).andExpect(jsonPath("$.responsibleMemberId").value(helper.toString()));

        mvc.perform(get(assignments() + "/open-items?memberId=" + helper).with(supervisor())).andExpect(status().isOk())
                .andExpect(jsonPath("$.tasks.length()").value(1))
                .andExpect(jsonPath("$.hearings.length()").value(1));

        // The open task keeps the case visible (an earlier rule); without it the end of the assignment closes the case.
        jdbc.update("update task set status = 'CANCELLED' where case_id = ?", caseId);
        mvc.perform(delete(assignments() + "/" + open(helper)).with(supervisor()).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(getCase(only(helper), caseId)).andExpect(status().isNotFound());
        assertThat(count("select count(*) from case_assignment where case_id = ? and member_id = ? and ended_at is not null",
                caseId, helper)).isEqualTo(1);
    }

    @Test
    void aFurtherPrincipalMemberChangesTheCase() throws Exception {
        add(colleague, "PRINCIPAL").andExpect(status().isCreated())
                .andExpect(jsonPath("$[?(@.role == 'PRINCIPAL')].memberName").value("Colleague Member"));

        mvc.perform(putCase(only(colleague), caseId, "{\"title\":\"Changed\",\"caseType\":\"COMMERCIAL\",\"openedOn\":\"2026-01-10\",\"version\":0}"))
                .andExpect(status().isOk());
    }

    @Test
    void refusesWhoMayNotBeAddedAndRecordsEveryChangeOfThePrimary() throws Exception {
        add(primary, "ASSISTANT").andExpect(status().isConflict());
        add(helper, "ASSISTANT").andExpect(status().isCreated());
        add(helper, "PRINCIPAL").andExpect(status().isConflict());
        add(member("Outsider", null, true), "ASSISTANT").andExpect(status().isUnprocessableEntity());
        add(colleague, "ALTERNATE").andExpect(status().isBadRequest());
        send(only(colleague), assignments(), "{\"memberId\":\"%s\",\"role\":\"ASSISTANT\"}".formatted(colleague))
                .andExpect(status().isForbidden());
        // The primary is not ended from here.
        mvc.perform(delete(assignments() + "/" + open(primary)).with(supervisor()).with(csrf())).andExpect(status().isNotFound());

        // The helper becomes the primary: the assistant assignment ends and so does the former primary's.
        mvc.perform(assign(supervisor(), caseId, "{\"primaryMemberId\":\"%s\",\"alternateMemberId\":null,\"version\":0}"
                .formatted(helper))).andExpect(status().isOk());

        mvc.perform(get(assignments()).with(supervisor())).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].role").value("PRIMARY"))
                .andExpect(jsonPath("$[0].memberName").value("Helper Member"))
                .andExpect(jsonPath("$[0].endedAt").doesNotExist());
        assertThat(count("select count(*) from case_assignment where case_id = ? and ended_at is null", caseId)).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("delete from case_assignment")).hasMessageContaining("not deleted");
        assertThatThrownBy(() -> jdbc.update("update case_assignment set started_at = now() where ended_at is not null"))
                .hasMessageContaining("once");
    }

    @Test
    void anAssignmentMadeBeforeTheHistoryEndsWithAnUnknownStart() throws Exception {
        jdbc.execute("truncate case_assignment");

        mvc.perform(assign(supervisor(), caseId, "{\"primaryMemberId\":\"%s\",\"alternateMemberId\":null,\"version\":0}"
                .formatted(colleague))).andExpect(status().isOk());

        assertThat(jdbc.queryForList("select member_id from case_assignment where started_at is null and ended_at is not null",
                UUID.class)).containsExactly(primary);
    }
}
