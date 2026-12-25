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

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.lawdesk.security.Permission;

/** LD-076: an administrator passes the rules that bind other users, with a reason, and every change is logged. */
@SpringBootTest
@AutoConfigureMockMvc
class AdministratorOverrideApiTest extends GovernmentIntakeTestSupport {

    private static final String REASON = "correcting an entry made by mistake";

    private UUID primary;
    private UUID administrator;
    private UUID caseId;

    @BeforeEach
    void aCaseAndAnAdministrator() throws Exception {
        primary = member("Primary Member");
        administrator = member("Administrator", "ADMIN", true);
        caseId = registered(registrar(primary), intake(firstInstanceCourt(), primary, ""));
    }

    @AfterEach
    void clearTheLog() {
        jdbc.execute("truncate case_status_history");
    }

    private RequestPostProcessor admin() {
        return scoped(administrator, "admin", java.util.List.of(), Permission.CASE_VIEW, Permission.CASE_EDIT, Permission.CASE_STATUS_CHANGE,
                Permission.ROLE_MANAGE, Permission.PROCEEDING_MANAGE, Permission.PROCEEDING_VIEW);
    }

    private RequestPostProcessor staff() {
        return scoped(administrator, "staff", java.util.List.of(), Permission.CASE_VIEW, Permission.CASE_EDIT, Permission.CASE_STATUS_CHANGE);
    }

    private static MockHttpServletRequestBuilder overriding(MockHttpServletRequestBuilder request, String reason) {
        MockHttpServletRequestBuilder with = request.header("X-Admin-Mode", "1");
        return reason == null ? with : with.header("X-Override-Reason", reason);
    }

    private long version() {
        return jdbc.queryForObject("select version from legal_case where id = ?", Long.class, caseId);
    }

    private ResultActions edit(RequestPostProcessor user, String reason, String title) throws Exception {
        MockHttpServletRequestBuilder request = put("/api/v1/cases/" + caseId).with(user).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"%s\",\"caseType\":\"COMMERCIAL\",\"subject\":\"Breach of supply contract\",\"openedOn\":\"2026-01-10\",\"version\":%d}"
                        .formatted(title, version()));
        return mvc.perform(reason == null ? request : overriding(request, reason));
    }

    private int logged() {
        return jdbc.queryForObject("select count(*) from admin_change_log where case_id = ?", Integer.class, caseId);
    }

    @Test
    void anAdministratorWhoIsNoMemberEditsACaseOnlyInAdministratorModeAndTheChangeIsLogged() throws Exception {
        edit(admin(), null, "Edited without the override").andExpect(status().isNotFound());
        assertThat(logged()).isZero();
        edit(admin(), REASON, "Edited by the administrator").andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Edited by the administrator"));
        assertThat(jdbc.queryForList("select operation || ' ' || table_name || ' ' || reason || ' ' || (old_row ->> 'title') || ' / ' || (new_row ->> 'title')"
                + " from admin_change_log where case_id = ? and table_name = 'legal_case'", String.class, caseId))
                .contains("UPDATE legal_case " + REASON + " Ministry v. Nile Trading / Edited by the administrator");
        assertThat(jdbc.queryForObject("select actor_id from admin_change_log where case_id = ? limit 1", UUID.class, caseId)).isEqualTo(administrator);
    }

    @Test
    void aChangeNeedsTheReasonAndOnlyAnAdministratorCanAskForTheOverride() throws Exception {
        for (String reason : new String[] {null, "", "too short"}) {
            MockHttpServletRequestBuilder request = overriding(put("/api/v1/cases/" + caseId).with(admin()).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON).content("{}"), reason);
            mvc.perform(request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.rule").value("OVERRIDE_REASON_REQUIRED"));
        }
        // LD-073: a direct edit is the administrator's alone, so the permission check answers before the case is looked at
        edit(staff(), REASON, "A member of staff asking").andExpect(status().isForbidden());
        assertThat(logged()).isZero();
    }

    @Test
    void readingInAdministratorModeNeedsNoReasonAndShowsTheCaseOutsideTheUsersScope() throws Exception {
        mvc.perform(get("/api/v1/cases/" + caseId).with(admin())).andExpect(status().isNotFound());
        mvc.perform(overriding(get("/api/v1/cases/" + caseId).with(admin()), null)).andExpect(status().isOk());
        assertThat(logged()).isZero();
    }

    @Test
    void anArchivedCaseIsEditedAndOpenedAgainOnlyByTheOverride() throws Exception {
        jdbc.update("update legal_case set status = 'ARCHIVED' where id = ?", caseId);
        edit(admin(), REASON, "Corrected while archived").andExpect(status().isOk());
        MockHttpServletRequestBuilder reopen = post("/api/v1/cases/" + caseId + "/status").with(admin()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\",\"version\":" + version() + "}");
        mvc.perform(reopen).andExpect(status().isNotFound());
        mvc.perform(overriding(post("/api/v1/cases/" + caseId + "/status").with(admin()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\",\"version\":" + version() + "}"), REASON))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        assertThat(jdbc.queryForObject("select status from legal_case where id = ?", String.class, caseId)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select count(*) from admin_change_log where case_id = ? and new_row ->> 'status' = 'ACTIVE'", Integer.class, caseId))
                .isEqualTo(1);
        // the same user, not in administrator mode, still cannot edit an archived case
        jdbc.update("update legal_case set status = 'ARCHIVED' where id = ?", caseId);
        edit(staff(), null, "No").andExpect(status().isForbidden());
    }

    @Test
    void theLifecycleStatusIsSetByHandAndTheCaseStatusMovesAnywhereOnlyInAdministratorMode() throws Exception {
        mvc.perform(post("/api/v1/cases/" + caseId + "/litigation-status").with(admin()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"NEW\",\"version\":" + version() + "}")).andExpect(status().isNotFound());
        mvc.perform(overriding(post("/api/v1/cases/" + caseId + "/litigation-status").with(admin()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"NEW\",\"version\":" + version() + "}"), REASON))
                .andExpect(status().isOk());
        mvc.perform(overriding(post("/api/v1/cases/" + caseId + "/litigation-status").with(admin()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"APPEALED\",\"version\":" + version() + "}"), REASON))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select override_reason from case_status_history where to_status = 'APPEALED'", String.class)).isEqualTo(REASON);
        // the lifecycle status follows the case status, but an administrator may set it by hand
        mvc.perform(overriding(post("/api/v1/cases/" + caseId + "/status").with(admin()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"CLOSED\",\"version\":" + version() + "}"), REASON)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));
    }

    @Test
    void theLogShowsBeforeAndAfterAndNobodyCanChangeOrRemoveIt() throws Exception {
        edit(admin(), REASON, "Logged change").andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/change-log?caseId=" + caseId).with(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].reason").value(REASON)).andExpect(jsonPath("$[0].before.title").value("Ministry v. Nile Trading"))
                .andExpect(jsonPath("$[0].after.title").value("Logged change"));
        mvc.perform(get("/api/v1/admin/change-log").with(staff())).andExpect(status().isForbidden());
        assertThatThrownBy(() -> jdbc.update("update admin_change_log set reason = 'x'")).hasMessageContaining("never changed or removed");
        assertThatThrownBy(() -> jdbc.update("delete from admin_change_log")).hasMessageContaining("never changed or removed");
        assertThatThrownBy(() -> jdbc.execute("truncate admin_change_log")).hasMessageContaining("never changed or removed");
    }

    @Test
    void ordinaryWorkIsNotLogged() throws Exception {
        mvc.perform(put("/api/v1/cases/" + caseId).with(as(primary, "member", Permission.CASE_VIEW, Permission.CASE_EDIT, Permission.ROLE_MANAGE)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"Ordinary edit\",\"caseType\":\"COMMERCIAL\",\"subject\":\"Breach of supply contract\",\"openedOn\":\"2026-01-10\",\"version\":"
                        + version() + "}")).andExpect(status().isOk());
        assertThat(logged()).isZero();
    }
}
