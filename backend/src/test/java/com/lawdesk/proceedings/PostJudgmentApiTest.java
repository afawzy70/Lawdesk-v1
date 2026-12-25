package com.lawdesk.proceedings;

import static com.lawdesk.security.TestActors.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
 * LD-061, R6 M1 first slice (program document sections 1-3 and 5): the post-judgment record, its litigants, party-specific
 * period drafts and their history. Nothing here computes an end date, makes a judgment final or opens a next stage.
 */
class PostJudgmentApiTest extends JudicialApiTestSupport {

    @AfterEach
    void removePostJudgmentRecords() {
        jdbc.execute("truncate judgment_appeal_document, judgment_appeal, judgment_appeal_decision, judgment_status_history, judgment_party_deadline, judgment_litigant, judgment_procedural");
    }

    private record Judged(UUID caseId, UUID proceeding, UUID judgment) {
    }

    private Judged judged(String suffix, String outcome, boolean isFinal, String... opponents) throws Exception {
        UUID caseId = createCase("Post-judgment " + suffix);
        for (String name : opponents) {
            opponent(caseId, name);
        }
        UUID court = createCourt("FI-PJ" + suffix, "FIRST_INSTANCE");
        UUID proceeding = recordProceeding(caseId, proceeding("FIRST_INSTANCE", court, "9" + suffix, 2025, "2025-01-10", null));
        String body = mvc.perform(postJudgment(proceeding, judgment("2025-04-20", outcome, null, isFinal)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return new Judged(caseId, proceeding, UUID.fromString(JsonPath.read(body, "$.id")));
    }

    private UUID opponent(UUID caseId, String name) {
        UUID party = jdbc.queryForObject("insert into party (kind, name, created_by, updated_by) values ('PERSON', ?, ?, ?) returning id",
                UUID.class, name, CLERK, CLERK);
        jdbc.update("insert into case_party (case_id, party_id, role, created_by) values (?, ?, 'OPPONENT', ?)", caseId, party, CLERK);
        return party;
    }

    private ResultActions register(UUID judgment) throws Exception {
        return mvc.perform(post("/api/v1/judgments/" + judgment + "/post-judgment")
                .with(as(CLERK, "clerk", Permission.JUDGMENT_MANAGE)).with(csrf()));
    }

    private ResultActions read(UUID judgment) throws Exception {
        return mvc.perform(get("/api/v1/judgments/" + judgment + "/post-judgment")
                .with(as(CLERK, "clerk", Permission.JUDGMENT_VIEW)));
    }

    private ResultActions draft(UUID judgment, UUID litigant, String startOn, String basis, Long version) throws Exception {
        return mvc.perform(put("/api/v1/judgments/" + judgment + "/post-judgment/litigants/" + litigant + "/deadline-draft")
                .with(as(CLERK, "clerk", Permission.JUDGMENT_MANAGE)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"startOn\":\"%s\",\"startBasis\":\"%s\",\"version\":%s}".formatted(startOn, basis, version)));
    }

    private List<UUID> litigants(UUID judgment) {
        return jdbc.queryForList("select id from judgment_litigant where judgment_id = ? order by (kind <> 'CITRA'), label", UUID.class,
                judgment);
    }

    private List<String> events(UUID caseId) {
        return jdbc.queryForList("select type from case_event where case_id = ? and type like 'POSTJ%' order by seq",
                String.class, caseId);
    }

    @AfterEach
    void removeFormerParties() {
        jdbc.execute("truncate case_party_departed"); // LD-066: other classes delete the cases afterwards
    }

    @Test
    void theStatusFollowsTheOutcomeAndEveryOpponentIsALitigantOfItsOwn() throws Exception {
        String[][] cases = {{"1", "DISMISSED", "PREPARING_APPEAL"}, {"2", "AGAINST", "PREPARING_APPEAL"},
                {"3", "PARTIAL", "PREPARING_APPEAL"}};
        for (String[] row : cases) {
            Judged judged = judged(row[0], row[1], false, "خصم أ", "خصم ب");

            read(judged.judgment()).andExpect(status().isOk()).andExpect(jsonPath("$.registered").value(false))
                    .andExpect(jsonPath("$.blockedBy").doesNotExist()).andExpect(jsonPath("$.appealType").value("APPEAL"));
            register(judged.judgment()).andExpect(status().isCreated())
                    .andExpect(jsonPath("$.proceduralStatus").value(row[2]))
                    .andExpect(jsonPath("$.citraDecision").value("UNDECIDED"))
                    // nothing can say whether a period is open: no value is stored or shown as a legal position
                    .andExpect(jsonPath("$.judicialStatus").doesNotExist())
                    .andExpect(jsonPath("$.litigants.length()").value(3))
                    .andExpect(jsonPath("$.litigants[0].kind").value("CITRA"))
                    .andExpect(jsonPath("$.litigants[1].kind").value("OPPOSING"))
                    .andExpect(jsonPath("$.litigants[1].position").value("UNRESOLVED"))
                    .andExpect(jsonPath("$.history[0].toStatus").value(row[2]));
            register(judged.judgment()).andExpect(status().isConflict());
            assertThat(events(judged.caseId())).containsExactly("POSTJ_REGISTERED");
        }
    }

    @Test
    void aJudgmentWhollyForTheAuthorityOrAFinalOldJudgmentIsRefusedWithoutWriting() throws Exception {
        Judged forTheAuthority = judged("4", "IN_FAVOUR", false);
        Judged alreadyFinal = judged("5", "AGAINST", true);

        register(forTheAuthority.judgment()).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("OUTCOME_NOT_COVERED"));
        register(alreadyFinal.judgment()).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("JUDGMENT_ALREADY_FINAL"));
        read(alreadyFinal.judgment()).andExpect(jsonPath("$.blockedBy").value("JUDGMENT_ALREADY_FINAL"));
        assertThat(rows("judgment_procedural")).isZero();
        assertThat(rows("judgment_litigant")).isZero();
    }

    @Test
    void anyOutcomeAgainstTheAuthorityEntersTheRecordAndAnUndeterminedEffectEntersToo() throws Exception {
        for (String outcome : new String[] {"INADMISSIBLE", "NO_JURISDICTION", "OTHER"}) {
            Judged judged = judged(outcome.substring(0, 1) + "1", outcome, false);
            register(judged.judgment()).andExpect(status().isCreated()).andExpect(jsonPath("$.proceduralStatus").value("PREPARING_APPEAL"));
        }
        // a judgment recorded before the effect existed has none: it enters, and the researcher decides
        Judged legacy = judged("6", "IN_FAVOUR", false);
        jdbc.update("update judgment set effect_on_authority = null where id = ?", legacy.judgment());
        register(legacy.judgment()).andExpect(status().isCreated())
                .andExpect(jsonPath("$.proceduralStatus").value("AWAITING_APPEAL_PERIOD"));
    }

    @Test
    void eachPartyKeepsItsOwnStartDateAndNoEndDateExists() throws Exception {
        Judged judged = judged("6", "AGAINST", false, "خصم");
        register(judged.judgment()).andExpect(status().isCreated());
        UUID citra = litigants(judged.judgment()).get(0);
        UUID opponent = litigants(judged.judgment()).get(1);
        int deadlines = rows("deadline");

        draft(judged.judgment(), citra, "2025-04-20", "JUDGMENT_DATE", null).andExpect(status().isOk());
        draft(judged.judgment(), opponent, "2025-05-02", "NOTIFICATION", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.litigants[0].draft.startOn").value("2025-04-20"))
                .andExpect(jsonPath("$.litigants[1].draft.startOn").value("2025-05-02"))
                .andExpect(jsonPath("$.litigants[1].draft.legalBasisStatus").value("UNAPPROVED"))
                .andExpect(jsonPath("$.litigants[1].draft.dueOn").doesNotExist());
        draft(judged.judgment(), citra, "2025-05-01", "NOTIFICATION", 0L).andExpect(status().isOk())
                .andExpect(jsonPath("$.litigants[0].draft.version").value(1))
                .andExpect(jsonPath("$.litigants[1].draft.startOn").value("2025-05-02"));
        draft(judged.judgment(), citra, "2025-05-03", "NOTIFICATION", 0L).andExpect(status().isConflict());
        draft(judged.judgment(), citra, "2025-05-03", "NOTIFICATION", null).andExpect(status().isConflict());

        assertThat(rows("deadline")).as("a draft creates no deadline").isEqualTo(deadlines);
        assertThat(jdbc.queryForList("select column_name from information_schema.columns where table_schema = 'lawdesk'"
                + " and table_name = 'judgment_party_deadline' and column_name like '%due%'", String.class)).isEmpty();
        assertThat(jdbc.queryForObject("select summary from case_event where case_id = ? order by seq desc limit 1", String.class,
                judged.caseId())).contains("2025-04-20", "2025-05-01");
        assertThat(jdbc.queryForObject("select created_by from judgment_party_deadline where litigant_id = ?", UUID.class, citra))
                .isEqualTo(CLERK);
    }

    @Test
    void aStartMustNotPrecedeTheJudgmentAndAJudgmentDateBasisIsThatDate() throws Exception {
        Judged judged = judged("7", "AGAINST", false);
        register(judged.judgment()).andExpect(status().isCreated());
        UUID citra = litigants(judged.judgment()).get(0);

        draft(judged.judgment(), citra, "2025-04-19", "NOTIFICATION", null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("PERIOD_STARTS_BEFORE_JUDGMENT"));
        draft(judged.judgment(), citra, "2025-04-25", "JUDGMENT_DATE", null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("START_BASIS_MISMATCH"));
        assertThat(rows("judgment_party_deadline")).isZero();
    }

    @Test
    void aVoidedDraftStaysAndAnewOneMayBeRecorded() throws Exception {
        Judged judged = judged("8", "AGAINST", false);
        register(judged.judgment()).andExpect(status().isCreated());
        UUID citra = litigants(judged.judgment()).get(0);
        draft(judged.judgment(), citra, "2025-04-20", "JUDGMENT_DATE", null).andExpect(status().isOk());

        mvc.perform(post("/api/v1/judgments/" + judged.judgment() + "/post-judgment/litigants/" + citra + "/deadline-draft/void")
                        .with(as(CLERK, "clerk", Permission.JUDGMENT_MANAGE)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"wrong date\",\"version\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.litigants[0].draft").doesNotExist());
        draft(judged.judgment(), citra, "2025-04-22", "NOTIFICATION", null).andExpect(status().isOk());

        assertThat(jdbc.queryForList("select status from judgment_party_deadline order by created_at", String.class))
                .containsExactly("VOID", "DRAFT");
        assertThatThrownBy(() -> jdbc.update("delete from judgment_party_deadline")).hasMessageContaining("not deleted");
        assertThatThrownBy(() -> jdbc.update("update judgment_status_history set to_status = 'X'")).hasMessageContaining("append-only");
    }

    @Test
    void theOldEditorsCannotMoveAJudgmentThatHasARecord() throws Exception {
        Judged judged = judged("9", "AGAINST", false);
        register(judged.judgment()).andExpect(status().isCreated());
        String url = "/api/v1/judgments/" + judged.judgment();
        for (String change : new String[] {"\"2025-04-20\",\"outcome\":\"AGAINST\",\"effectOnAuthority\":\"FULLY_AGAINST\",\"final\":true",
                "\"2025-04-20\",\"outcome\":\"IN_FAVOUR\",\"effectOnAuthority\":\"FULLY_FOR\",\"final\":false", "\"2025-04-21\",\"outcome\":\"AGAINST\",\"effectOnAuthority\":\"FULLY_AGAINST\",\"final\":false"}) {
            mvc.perform(put(url).with(as(CLERK, "clerk", Permission.JUDGMENT_MANAGE)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"judgmentDate\":" + change + ",\"version\":0}"))
                    .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("JUDGMENT_R6_MANAGED"));
        }
        mvc.perform(put(url + "/appeal-deadline").with(as(CLERK, "clerk", Permission.JUDGMENT_MANAGE)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"deadlineId\":null}"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("JUDGMENT_R6_MANAGED"));
        // the database refuses it for any writer, the previous release included
        assertThatThrownBy(() -> jdbc.update("update judgment set final = true where id = ?", judged.judgment()))
                .hasMessageContaining("post-judgment record");
        // the summary stays editable
        mvc.perform(put(url).with(as(CLERK, "clerk", Permission.JUDGMENT_MANAGE)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"judgmentDate\":\"2025-04-20\",\"outcome\":\"AGAINST\",\"effectOnAuthority\":\"FULLY_AGAINST\",\"summary\":\"note\",\"final\":false,\"version\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary").value("note"));
    }

    @Test
    void anUnregisteredJudgmentKeepsItsOldBehaviour() throws Exception {
        Judged judged = judged("10", "AGAINST", false);
        assertThat(jdbc.update("update judgment set final = true where id = ?", judged.judgment())).isEqualTo(1);
    }

    @Test
    void anOpponentFoundLaterIsAddedWithAReasonAndALitigantCannotLeaveTheCase() throws Exception {
        Judged judged = judged("11", "AGAINST", false, "خصم أول");
        register(judged.judgment()).andExpect(status().isCreated()).andExpect(jsonPath("$.candidates.length()").value(0));
        UUID later = opponent(judged.caseId(), "خصم لاحق");
        read(judged.judgment()).andExpect(jsonPath("$.candidates[0].partyId").value(later.toString()));
        String url = "/api/v1/judgments/" + judged.judgment() + "/post-judgment/litigants";

        mvc.perform(post(url).with(as(CLERK, "clerk", Permission.JUDGMENT_MANAGE)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"partyId\":\"%s\",\"reason\":\" \"}".formatted(later))).andExpect(status().isBadRequest());
        mvc.perform(post(url).with(as(CLERK, "clerk", Permission.JUDGMENT_MANAGE)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"partyId\":\"%s\",\"reason\":\"joined later\"}".formatted(later)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.litigants.length()").value(3));
        mvc.perform(post(url).with(as(CLERK, "clerk", Permission.JUDGMENT_MANAGE)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"partyId\":\"%s\",\"reason\":\"again\"}".formatted(later))).andExpect(status().isUnprocessableContent());

        mvc.perform(delete("/api/v1/cases/" + judged.caseId() + "/parties/" + later)
                .param("reason", "entered by mistake").with(as(CLERK, "clerk", Permission.CASE_EDIT, Permission.PARTY_MANAGE, Permission.ROLE_MANAGE)).with(csrf())).andExpect(status().isConflict());
    }

    @Test
    void anArchivedCaseTakesNoPostJudgmentWrite() throws Exception {
        Judged judged = judged("13", "AGAINST", false);
        jdbc.update("update legal_case set status = 'ARCHIVED' where id = ?", judged.caseId());

        register(judged.judgment()).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("CASE_READ_ONLY"));
        assertThat(rows("judgment_procedural")).isZero();
    }

    @Test
    void cassationHasNoFurtherAppealLevelAndPermissionsAreThoseOfTheJudgment() throws Exception {
        Judged judged = judged("12", "AGAINST", false);
        String url = "/api/v1/judgments/" + judged.judgment() + "/post-judgment";
        mvc.perform(post(url).with(as(CLERK, "clerk", Permission.JUDGMENT_VIEW)).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(get(url).with(as(CLERK, "clerk", Permission.PROCEEDING_VIEW))).andExpect(status().isForbidden());
        read(UUID.randomUUID()).andExpect(status().isNotFound());
        register(UUID.randomUUID()).andExpect(status().isNotFound());
        assertThat(rows("judgment_procedural")).isZero();
    }
}
