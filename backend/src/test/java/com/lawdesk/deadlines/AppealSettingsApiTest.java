package com.lawdesk.deadlines;

import static com.lawdesk.security.TestActors.as;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;
import com.lawdesk.security.Permission;

/** LD-063 (program document section 4): entries are kept with every version, and none can be activated. Test data only. */
class AppealSettingsApiTest extends DeadlineTestSupport {

    private static final String URL = "/api/v1/appeal-deadline-settings";
    private static final UUID MANAGER = UUID.fromString("00000000-0000-4000-8000-0000000000c1");
    private static final UUID STAFF = UUID.fromString("00000000-0000-4000-8000-0000000000c2");

    @BeforeEach
    void people() {
        person(MANAGER, "appeal.manager", "LEGAL_MANAGER");
        person(STAFF, "appeal.staff", "LEGAL_STAFF");
    }

    @AfterEach
    void removeEntries() {
        jdbc.execute("truncate appeal_deadline_setting_version, appeal_deadline_setting");
        jdbc.update("delete from user_role where user_id in (?, ?)", MANAGER, STAFF);
        jdbc.update("delete from app_user where id in (?, ?)", MANAGER, STAFF);
    }

    private void person(UUID id, String username, String role) {
        jdbc.update("insert into app_user (id, username, email, display_name, password_hash, created_by, updated_by)"
                + " values (?, ?, ?, ?, 'x', ?, ?)", id, username, username + "@example.invalid", username, id, id);
        jdbc.update("insert into user_role (user_id, role_id) select ?, id from app_role where code = ?", id, role);
    }

    private static String body(int days, String status, String to, Long version) {
        return """
                {"judgmentLevel":"FIRST_INSTANCE","appealType":"APPEAL","claimType":"ORDINARY","periodDays":%d,
                 "startBasis":"JUDGMENT_DATE","legalReference":"TEST ONLY reference","effectiveFrom":"2026-01-01","effectiveTo":%s,
                 "status":"%s","version":%s}""".formatted(days, to == null ? "null" : "\"" + to + "\"", status, version);
    }

    private ResultActions create(UUID who, String json) throws Exception {
        return mvc.perform(post(URL).with(as(who, "u", Permission.DEADLINE_MANAGE)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    @Test
    void anEntryKeepsEveryVersionAndCannotBeActivatedOrDeleted() throws Exception {
        String created = create(MANAGER, body(7, "DRAFT", null, null)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.id");

        mvc.perform(put(URL + "/" + id).with(as(MANAGER, "u", Permission.DEADLINE_MANAGE)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body(9, "SUSPENDED", "2027-01-01", 0L)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        mvc.perform(put(URL + "/" + id).with(as(MANAGER, "u", Permission.DEADLINE_MANAGE)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body(11, "DRAFT", null, 0L)))
                .andExpect(status().isConflict());
        mvc.perform(get(URL + "/" + id + "/versions").with(as(MANAGER, "u", Permission.DEADLINE_VIEW)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].periodDays").value(7)).andExpect(jsonPath("$[1].periodDays").value(9))
                .andExpect(jsonPath("$[1].changedByName").value("appeal.manager"));
        create(MANAGER, body(7, "ACTIVE", null, null)).andExpect(status().isBadRequest());
        create(MANAGER, body(7, "DRAFT", "2026-01-01", null)).andExpect(status().isBadRequest());

        assertThatThrownBy(() -> jdbc.update("update appeal_deadline_setting set status = 'ACTIVE'")).hasMessageContaining("not_activatable");
        assertThatThrownBy(() -> jdbc.update("delete from appeal_deadline_setting")).hasMessageContaining("not deleted");
        assertThatThrownBy(() -> jdbc.update("delete from appeal_deadline_setting_version")).hasMessageContaining("append-only");
        assertThat(jdbc.queryForObject("select count(*) from audit_event where target_type = 'APPEAL_DEADLINE_SETTING'", Integer.class))
                .isGreaterThanOrEqualTo(2);
    }

    @Test
    void onlyTheAdministratorOrTheLegalAffairsManagerReachTheEntries() throws Exception {
        create(STAFF, body(7, "DRAFT", null, null)).andExpect(status().isForbidden());
        mvc.perform(get(URL).with(as(STAFF, "u", Permission.DEADLINE_VIEW))).andExpect(status().isForbidden());
        mvc.perform(get(URL).with(as(MANAGER, "u", Permission.DEADLINE_VIEW))).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }
}
