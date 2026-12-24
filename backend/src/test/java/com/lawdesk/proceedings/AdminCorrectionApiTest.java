package com.lawdesk.proceedings;

import static com.lawdesk.security.TestActors.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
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

/** LD-076: the correction procedures of a system administrator; the database rules stay and each change is logged. */
class AdminCorrectionApiTest extends JudicialApiTestSupport {

    private static final String REASON = "the number was typed wrongly at intake";

    @AfterEach
    void clean() {
        jdbc.execute("truncate judgment_appeal_document, judgment_appeal, judgment_appeal_decision, judgment_status_history, judgment_party_deadline, judgment_litigant, judgment_procedural");
        jdbc.execute("truncate case_party_departed");
        jdbc.update("delete from notification");
    }

    private ResultActions correct(String path, String body, boolean administrator) throws Exception {
        return mvc.perform(post("/api/v1/admin/corrections/" + path)
                .with(administrator ? as(CLERK, "clerk", Permission.ROLE_MANAGE) : as(CLERK, "clerk", Permission.PROCEEDING_MANAGE))
                .with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String number(UUID court, String number, long version, String reason, boolean confirm) {
        return """
                {"courtId":"%s","courtCaseNumber":"%s","courtCaseYear":2025,"version":%d,"reason":"%s","confirm":%s}"""
                .formatted(court, number, version, reason, confirm);
    }

    @Test
    void theNumberIsCorrectedWithAReasonAndAConfirmationAndStaysUniqueAndIsLogged() throws Exception {
        UUID court = createCourt("FI-AC1", "FIRST_INSTANCE");
        UUID mine = recordProceeding(createCase("Number A"), proceeding("FIRST_INSTANCE", court, "10", 2025, "2025-01-10", null));
        recordProceeding(createCase("Number B"), proceeding("FIRST_INSTANCE", court, "11", 2025, "2025-01-10", null));
        String url = "proceedings/" + mine + "/case-number";

        correct(url, number(court, "12", 0, REASON, true), false).andExpect(status().isForbidden());
        correct(url, number(court, "12", 0, REASON, false), true).andExpect(status().isBadRequest());
        correct(url, number(court, "12", 0, "short", true), true).andExpect(status().isBadRequest());
        correct(url, number(court, "11", 0, REASON, true), true).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select court_case_number from proceeding where id = ?", String.class, mine)).isEqualTo("10");
        assertThat(jdbc.queryForObject("select count(*) from admin_change_log where row_id = ?", Integer.class, mine)).isZero();

        correct(url, number(court, "12", 0, REASON, true), true).andExpect(status().isOk())
                .andExpect(jsonPath("$.courtCaseNumber").value("12"));
        assertThat(jdbc.queryForList("select reason || ' ' || (old_row ->> 'court_case_number') || '>' || (new_row ->> 'court_case_number')"
                + " from admin_change_log where row_id = ? and table_name = 'proceeding'", String.class, mine))
                .containsExactly(REASON + " 10>12");
        assertThat(jdbc.queryForObject("select count(*) from pg_indexes where indexname = 'proceeding_court_number_unique'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void aCaseStartsAtAnAppealOnlyWhenTheEarlierStagesAreMarkedNotRecorded() throws Exception {
        UUID caseId = createCase("Unrecorded start");
        UUID appealCourt = createCourt("AP-AC2", "APPEAL");
        UUID firstCourt = createCourt("FI-AC2", "FIRST_INSTANCE");
        mvc.perform(postProceeding(caseId, proceeding("APPEAL", appealCourt, "5", 2025, "2025-03-01", null)))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("PARENT_PROCEEDING_REQUIRED"));
        String start = """
                {"stage":"APPEAL","courtId":"%s","courtCaseNumber":"5","courtCaseYear":2025,"filingDate":"2025-03-01",
                 "authorityCapacities":["APPELLANT"],"reason":"%s","confirm":true}""".formatted(appealCourt,
                "the first-instance file was handled outside the system");
        correct("cases/" + caseId + "/unrecorded-start", start, false).andExpect(status().isForbidden());
        correct("cases/" + caseId + "/unrecorded-start", start, true).andExpect(status().isCreated())
                .andExpect(jsonPath("$.earlierStagesUnrecorded").value(true)).andExpect(jsonPath("$.parentProceedingId").doesNotExist());
        assertThat(jdbc.queryForObject("select count(*) from admin_change_log where case_id = ? and table_name = 'proceeding'",
                Integer.class, caseId)).isEqualTo(1);

        // a case that has its first instance recorded takes the ordinary road
        UUID other = createCase("Recorded first instance");
        recordProceeding(other, proceeding("FIRST_INSTANCE", firstCourt, "6", 2025, "2025-01-10", null));
        correct("cases/" + other + "/unrecorded-start", start.replace("\"5\"", "\"7\""), true)
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("UNRECORDED_START_NOT_ALLOWED"));
        // first instance never starts so, and the database check still refuses the shape
        assertThatThrownBy(() -> jdbc.update("update proceeding set earlier_stages_unrecorded = true where stage = 'FIRST_INSTANCE'"))
                .hasMessageContaining("proceeding_parent_by_stage");
    }

    @Test
    void aStageWithAJudgmentIsNotMovedButItsCapacityAndMarkAreCorrectedOtherwise() throws Exception {
        UUID caseId = createCase("Stage fix");
        UUID appealCourt = createCourt("AP-AC3", "APPEAL");
        String start = """
                {"stage":"APPEAL","courtId":"%s","courtCaseNumber":"8","courtCaseYear":2025,"filingDate":"2025-03-01",
                 "reason":"the first-instance file was handled outside the system","confirm":true}""".formatted(appealCourt);
        UUID appeal = UUID.fromString(JsonPath.read(correct("cases/" + caseId + "/unrecorded-start", start, true)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id"));
        String fix = """
                {"stage":"APPEAL","earlierStagesUnrecorded":true,"authorityCapacities":["APPELLEE"],"version":0,"reason":"%s","confirm":true}"""
                .formatted("the authority was the respondent in this appeal");
        correct("proceedings/" + appeal + "/stage", fix, true).andExpect(status().isOk())
                .andExpect(jsonPath("$.authorityCapacities[0]").value("APPELLEE")).andExpect(jsonPath("$.version").value(1));
        mvc.perform(postJudgment(appeal, judgment("2025-06-01", "AGAINST", null, false))).andExpect(status().isCreated());
        correct("proceedings/" + appeal + "/stage", fix.replace("\"version\":0", "\"version\":1"), true)
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("STAGE_HAS_RECORDS"));
    }

    @Test
    void aFrozenJudgmentIsCorrectedOnlyByTheProcedureThenThePeriodsFollowAndTheResearcherIsTold() throws Exception {
        UUID caseId = createCase("Frozen judgment");
        UUID court = createCourt("FI-AC4", "FIRST_INSTANCE");
        UUID proceeding = recordProceeding(caseId, proceeding("FIRST_INSTANCE", court, "9", 2025, "2025-01-10", null));
        UUID judgment = UUID.fromString(JsonPath.read(mvc.perform(postJudgment(proceeding, judgment("2025-04-20", "AGAINST", null, false)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id"));
        String username = "ac" + UUID.randomUUID().toString().substring(0, 8);
        UUID researcher = jdbc.queryForObject("""
                insert into app_user (username, email, display_name, password_hash, enabled, created_by, updated_by)
                values (?, ?, 'Researcher', 'x', true, gen_random_uuid(), gen_random_uuid()) returning id""", UUID.class,
                username, username + "@example.invalid");
        jdbc.update("update legal_case set primary_member_id = ? where id = ?", researcher, caseId);
        mvc.perform(post("/api/v1/judgments/" + judgment + "/post-judgment").with(as(CLERK, "clerk", Permission.JUDGMENT_MANAGE)).with(csrf()))
                .andExpect(status().isCreated());
        UUID citra = jdbc.queryForObject("select id from judgment_litigant where judgment_id = ? and kind = 'CITRA'", UUID.class, judgment);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/v1/judgments/" + judgment + "/post-judgment/litigants/" + citra + "/deadline-draft")
                        .with(as(CLERK, "clerk", Permission.JUDGMENT_MANAGE)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"startOn\":\"2025-04-20\",\"startBasis\":\"JUDGMENT_DATE\"}"))
                .andExpect(status().isOk());
        assertThatThrownBy(() -> jdbc.update("update judgment set judgment_date = '2025-04-22' where id = ?", judgment))
                .hasMessageContaining("post-judgment record");

        String fix = """
                {"judgmentDate":"2025-04-22","outcome":"PARTIAL","effectOnAuthority":"PARTLY_AGAINST","final":false,"version":0,
                 "reason":"%s","confirm":%s}""";
        String reason = "the clerk copied the date of the session instead of the date of the judgment";
        correct("judgments/" + judgment + "/frozen", fix.formatted(reason, false), true).andExpect(status().isBadRequest());
        correct("judgments/" + judgment + "/frozen", fix.formatted(reason, true), false).andExpect(status().isForbidden());
        correct("judgments/" + judgment + "/frozen", fix.formatted(reason, true), true).andExpect(status().isOk())
                .andExpect(jsonPath("$.judgment.judgmentDate").value("2025-04-22"))
                .andExpect(jsonPath("$.draftsMoved").value(1)).andExpect(jsonPath("$.notified").value(1));

        assertThat(jdbc.queryForObject("select start_on::text from judgment_party_deadline where litigant_id = ? and status = 'DRAFT'",
                String.class, citra)).isEqualTo("2025-04-22");
        assertThat(jdbc.queryForObject("select count(*) from notification where type = 'JUDGMENT_CORRECTED' and user_id = ?",
                Integer.class, researcher)).isEqualTo(1);
        assertThat(jdbc.queryForList("select (old_row ->> 'judgment_date') || '>' || (new_row ->> 'judgment_date') || ' ' || reason"
                + " from admin_change_log where row_id = ? and table_name = 'judgment'", String.class, judgment))
                .containsExactly("2025-04-20>2025-04-22 " + reason);
        // the guard is still in force for everything else
        assertThatThrownBy(() -> jdbc.update("update judgment set judgment_date = '2025-04-25' where id = ?", judgment))
                .hasMessageContaining("post-judgment record");
        assertThat(List.of(jdbc.queryForObject("select count(*) from admin_change_log", Integer.class))).allMatch(n -> n >= 2);
    }
}
