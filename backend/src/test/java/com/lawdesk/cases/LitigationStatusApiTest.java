package com.lawdesk.cases;

import static com.lawdesk.security.TestActors.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.lawdesk.security.Permission;

/** LD-076: the status of a case changes along the approved transitions, with its history. */
@SpringBootTest
@AutoConfigureMockMvc
class LitigationStatusApiTest extends GovernmentIntakeTestSupport {

    private UUID primary;
    private UUID caseId;
    private final String tomorrow = LocalDate.now(ZoneOffset.UTC).plusDays(1).toString();

    @BeforeEach
    void aRegisteredCase() throws Exception {
        primary = member("Primary Member");
        caseId = registered(registrar(primary), intake(firstInstanceCourt(), primary, ""));
    }

    private RequestPostProcessor member() {
        return as(primary, "member", Permission.CASE_VIEW, Permission.CASE_STATUS_CHANGE);
    }

    private RequestPostProcessor administrator() {
        return as(primary, "admin", Permission.CASE_VIEW, Permission.CASE_STATUS_CHANGE, Permission.ROLE_MANAGE);
    }

    private long version() {
        return jdbc.queryForObject("select version from legal_case where id = ?", Long.class, caseId);
    }

    private ResultActions move(RequestPostProcessor user, String fields) throws Exception {
        return mvc.perform(post("/api/v1/cases/" + caseId + "/litigation-status").with(user).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{" + fields + ",\"version\":" + version() + "}"));
    }

    private String current() {
        return jdbc.queryForObject("select litigation_status from legal_case where id = ?", String.class, caseId);
    }

    @Test
    void listsTheApprovedStatusesWithTheirTransitions() throws Exception {
        mvc.perform(get("/api/v1/litigation-statuses").with(member())).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(36))
                .andExpect(jsonPath("$[?(@.status=='NEW')].next[0]").value("ASSIGNED"))
                .andExpect(jsonPath("$[?(@.status=='ARCHIVED')].final").value(true));
    }

    @Test
    void theFirstRecordingMayBeAnyStatusAndTheHistoryKeepsIt() throws Exception {
        move(member(), "\"status\":\"NEW\",\"note\":\"registered\"").andExpect(status().isOk())
                .andExpect(jsonPath("$.details.litigationStatus").value("NEW"));
        assertThat(current()).isEqualTo("NEW");
        mvc.perform(get("/api/v1/cases/" + caseId + "/litigation-status/history").with(member())).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].fromStatus").doesNotExist())
                .andExpect(jsonPath("$[0].toStatus").value("NEW")).andExpect(jsonPath("$[0].note").value("registered"));
    }

    @Test
    void anApprovedTransitionIsAppliedAndAnUnapprovedOneRefused() throws Exception {
        move(member(), "\"status\":\"NEW\"").andExpect(status().isOk());
        move(member(), "\"status\":\"ASSIGNED\"").andExpect(status().isOk());
        move(member(), "\"status\":\"ACTIVE\",\"nextHearingOn\":\"" + tomorrow + "\"").andExpect(status().isUnprocessableEntity());
        assertThat(current()).isEqualTo("ASSIGNED");
        assertThat(jdbc.queryForObject("select count(*) from case_status_history where case_id = ?", Integer.class, caseId)).isEqualTo(2);
    }

    @Test
    void theSameStatusIsNotARecordedChange() throws Exception {
        move(member(), "\"status\":\"NEW\"").andExpect(status().isOk());
        move(member(), "\"status\":\"NEW\"").andExpect(status().isUnprocessableEntity());
    }

    @Test
    void aStatusThatNeedsTheNextSessionRefusesWithoutIt() throws Exception {
        move(member(), "\"status\":\"ACTIVE\"").andExpect(status().isBadRequest());
        move(member(), "\"status\":\"ACTIVE\",\"nextHearingOn\":\"2020-01-01\"").andExpect(status().isBadRequest());
        move(member(), "\"status\":\"ACTIVE\",\"nextHearingOn\":\"" + tomorrow + "\"").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select next_hearing_on::text from case_status_history where case_id = ?", String.class, caseId))
                .isEqualTo(tomorrow);
    }

    @Test
    void aStatusOfWaitingRecordsWhoMustActAndByWhen() throws Exception {
        move(member(), "\"status\":\"ACTIVE\",\"nextHearingOn\":\"" + tomorrow + "\"").andExpect(status().isOk());
        move(member(), "\"status\":\"AWAITING_BRIEF\",\"nextHearingOn\":\"" + tomorrow + "\"").andExpect(status().isBadRequest());
        move(member(), "\"status\":\"AWAITING_BRIEF\",\"nextHearingOn\":\"" + tomorrow + "\",\"waitingParty\":\"The authority\",\"waitingUntil\":\""
                + tomorrow + "\"").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select waiting_party from case_status_history where to_status = 'AWAITING_BRIEF'", String.class))
                .isEqualTo("The authority");
    }

    @Test
    void onlyAnAdministratorLeavesTheApprovedTransitionsAndWithAReason() throws Exception {
        move(member(), "\"status\":\"NEW\"").andExpect(status().isOk());
        move(member(), "\"status\":\"DRAFTING\",\"overrideReason\":\"a shortcut\"").andExpect(status().isForbidden());
        move(administrator(), "\"status\":\"LAPSED\"").andExpect(status().isUnprocessableEntity());
        move(administrator(), "\"status\":\"LAPSED\",\"overrideReason\":\"recorded late\"").andExpect(status().isOk());
        assertThat(current()).isEqualTo("LAPSED");
        assertThat(jdbc.queryForObject("select override_reason from case_status_history where to_status = 'LAPSED'", String.class))
                .isEqualTo("recorded late");
    }

    @Test
    void aStaleVersionIsAConflict() throws Exception {
        mvc.perform(post("/api/v1/cases/" + caseId + "/litigation-status").with(member()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"NEW\",\"version\":" + (version() + 5) + "}"))
                .andExpect(status().isConflict());
    }

    @Test
    void theHistoryIsNeverChangedOrRemoved() throws Exception {
        move(member(), "\"status\":\"NEW\"").andExpect(status().isOk());
        assertThatThrownBy(() -> jdbc.update("delete from case_status_history")).hasMessageContaining("never changed or removed");
        assertThatThrownBy(() -> jdbc.update("update case_status_history set note = 'x'")).hasMessageContaining("never changed or removed");
    }

    @Test
    void theStatusIsNotChangedByAnEditOfTheCase() throws Exception {
        move(member(), "\"status\":\"NEW\"").andExpect(status().isOk());
        String body = """
                {"title":"Ministry v. Nile Trading","caseType":"COMMERCIAL","subject":"Breach of supply contract","openedOn":"2026-01-10",
                 "version":%d,"details":{"litigationStatus":"ARCHIVED"}}""".formatted(version());
        mvc.perform(putCase(as(primary, "editor", Permission.CASE_VIEW, Permission.CASE_EDIT), caseId, body))
                .andExpect(status().isBadRequest());
        assertThat(current()).isEqualTo("NEW");
    }

    private String lifecycle() {
        return jdbc.queryForObject("select status from legal_case where id = ?", String.class, caseId);
    }

    @Test
    void theLifecycleStatusFollowsTheMainStatusAndIsNeverSetByHand() throws Exception {
        move(member(), "\"status\":\"NEW\"").andExpect(status().isOk());
        assertThat(lifecycle()).isEqualTo("OPEN");
        move(member(), "\"status\":\"ASSIGNED\"").andExpect(status().isOk());
        move(member(), "\"status\":\"UNDER_STUDY\"").andExpect(status().isOk());
        move(member(), "\"status\":\"AWAITING_SERVICE\",\"nextHearingOn\":\"" + tomorrow + "\",\"waitingParty\":\"The court\",\"waitingUntil\":\""
                + tomorrow + "\"").andExpect(status().isOk());
        assertThat(lifecycle()).isEqualTo("ACTIVE");
        move(member(), "\"status\":\"ACTIVE\",\"nextHearingOn\":\"" + tomorrow + "\"").andExpect(status().isOk());
        move(member(), "\"status\":\"STAYED_PENDING\"").andExpect(status().isOk());
        assertThat(lifecycle()).isEqualTo("SUSPENDED");
        mvc.perform(post("/api/v1/cases/" + caseId + "/status").with(as(primary, "editor", Permission.CASE_VIEW, Permission.CASE_STATUS_CHANGE))
                .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"ACTIVE\",\"version\":" + version() + "}")).andExpect(status().isUnprocessableEntity());
        assertThat(lifecycle()).isEqualTo("SUSPENDED");
    }

    @Test
    void endingACaseClosesItAndReopeningNeedsAReason() throws Exception {
        move(member(), "\"status\":\"SETTLED\"").andExpect(status().isOk());
        assertThat(lifecycle()).isEqualTo("CLOSED");
        move(member(), "\"status\":\"UNDER_EXECUTION\"").andExpect(status().isUnprocessableEntity());
        move(member(), "\"status\":\"UNDER_EXECUTION\",\"note\":\"execution opened\"").andExpect(status().isOk());
        assertThat(lifecycle()).isEqualTo("ACTIVE");
    }

    @Test
    void theArchiveArchivesTheCaseAndNothingChangesAfterIt() throws Exception {
        move(member(), "\"status\":\"NEW\"").andExpect(status().isOk());
        move(member(), "\"status\":\"ARCHIVED\"").andExpect(status().isOk());
        assertThat(lifecycle()).isEqualTo("ARCHIVED");
        move(administrator(), "\"status\":\"ASSIGNED\",\"overrideReason\":\"mistake\"").andExpect(status().isUnprocessableEntity());
    }

    @Test
    void anEndingStatusStopsAtTheOpenItemsOfTheClosingCheck() throws Exception {
        jdbc.update("insert into task (case_id, title, assignee_id, created_by, updated_by) values (?, 'SYNTH-DOC open task', ?, ?, ?)",
                caseId, primary, primary, primary);
        move(member(), "\"status\":\"SETTLED\"").andExpect(status().isUnprocessableEntity());
        assertThat(lifecycle()).isEqualTo("OPEN");
        move(member(), "\"status\":\"SETTLED\",\"acknowledgeOpenItems\":true").andExpect(status().isOk());
        assertThat(lifecycle()).isEqualTo("CLOSED");
    }

    @Test
    void theListFindsTheCasesThatHaveNoStatusYet() throws Exception {
        mvc.perform(get("/api/v1/cases?litigationStatus=NONE").with(as(primary, "viewer", Permission.CASE_VIEW)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(1));
        move(member(), "\"status\":\"NEW\"").andExpect(status().isOk());
        mvc.perform(get("/api/v1/cases?litigationStatus=NONE").with(as(primary, "viewer", Permission.CASE_VIEW)))
                .andExpect(jsonPath("$.totalItems").value(0));
        mvc.perform(get("/api/v1/cases?litigationStatus=NEW").with(as(primary, "viewer", Permission.CASE_VIEW)))
                .andExpect(jsonPath("$.totalItems").value(1)).andExpect(jsonPath("$.items[0].litigationStatus").value("NEW"));
    }
}
