package com.lawdesk.pleadings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;

/**
 * LD-070: a new judgment is stored only with a result on every request it could decide; a judgment recorded before keeps
 * what it has. Attendance and service are facts per litigant whose earlier versions stay.
 */
class JudgmentResultsAndAttendanceApiTest extends PleadingsTestSupport {

    private static String judgmentBody(String claimResults) {
        return "{\"judgmentDate\":\"2026-09-28\",\"outcome\":\"PARTIAL\",\"effectOnAuthority\":\"PARTLY_AGAINST\",\"final\":false"
                + (claimResults == null ? "" : ",\"claimResults\":[" + claimResults + "]") + "}";
    }

    private static String result(UUID claim) {
        return "{\"claimId\":\"" + claim + "\",\"result\":\"NOT_DECIDED\"}";
    }

    private static String path(UUID proceeding) {
        return "/api/v1/proceedings/" + proceeding + "/judgment";
    }

    @Test
    void aJudgmentWithoutEveryRequestsResultIsNotStored() throws Exception {
        UUID caseId = newCase();
        UUID proceeding = firstInstance(caseId);
        UUID first = claim(caseId, "Compensation");
        UUID second = claim(caseId, "Refund");

        post(everything(), path(proceeding), judgmentBody(null)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("JUDGMENT_CLAIM_RESULTS_MISSING"));
        post(everything(), path(proceeding), judgmentBody(result(first))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("JUDGMENT_CLAIM_RESULTS_MISSING"));
        post(everything(), path(proceeding), judgmentBody(result(first) + "," + result(first) + "," + result(second)))
                .andExpect(status().isBadRequest());
        assertThat(count("select count(*) from judgment")).isZero();
        assertThat(count("select count(*) from claim_result")).isZero();

        post(everything(), path(proceeding), judgmentBody(result(first) + "," + result(second)))
                .andExpect(status().isCreated());
        assertThat(count("select count(*) from claim_result")).isEqualTo(2);
    }

    @Test
    void aRequestMadeAfterTheJudgmentOrInALaterStageIsNotAskedFor() throws Exception {
        UUID caseId = newCase();
        UUID first = firstInstance(caseId);
        UUID appeal = proceeding(caseId, "APPEAL", first, "2026-10-01");
        UUID later = claim(caseId, "made afterwards");
        UUID onAppeal = claim(caseId, "made on appeal");
        jdbc.update("update claim set submitted_on = '2026-09-29' where id = ?", later);
        jdbc.update("update claim set stage_id = ? where id = ?", appeal, onAppeal);

        post(everything(), path(first), judgmentBody(null)).andExpect(status().isCreated());
    }

    @Test
    void aJudgmentRecordedBeforeIsEditedWithoutBeingMadeToAddResults() throws Exception {
        UUID caseId = newCase();
        UUID proceeding = firstInstance(caseId);
        claim(caseId, "Compensation");
        UUID old = judgment(proceeding, "2026-09-28");

        put(everything(), "/api/v1/judgments/" + old,
                "{\"judgmentDate\":\"2026-09-28\",\"outcome\":\"PARTIAL\",\"effectOnAuthority\":\"PARTLY_AGAINST\",\"summary\":\"corrected\",\"final\":false,\"version\":0}")
                .andExpect(status().isOk());
    }

    @Test
    void attendanceAndServiceAreRecordedPerPartyAndEarlierVersionsStay() throws Exception {
        UUID caseId = newCase();
        UUID judgment = judgment(firstInstance(caseId), "2026-09-28");
        UUID other = jdbc.queryForObject("""
                insert into party (kind, name, created_by, updated_by) values ('PERSON', 'SYNTH-OPPONENT', ?, ?)
                returning id""", UUID.class, USER, USER);
        UUID opponent = jdbc.queryForObject(
                "insert into case_party (case_id, party_id, role, created_by) values (?, ?, 'OPPONENT', ?) returning id",
                UUID.class, caseId, other, USER);
        UUID proof = document(caseId, "service report");
        String url = "/api/v1/judgments/" + judgment + "/attendance";

        // No party stands for the authority, so it has its own line.
        get(everything(), url).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].casePartyId").value(Matchers.nullValue()))
                .andExpect(jsonPath("$[1].partyName").value("SYNTH-OPPONENT"));

        post(everything(), url, "{\"entries\":[{\"casePartyId\":\"" + opponent + "\",\"attendance\":\"ABSENT\"}]}")
                .andExpect(status().isOk());
        post(everything(), url, "{\"entries\":[{\"casePartyId\":\"" + opponent + "\",\"attendance\":\"ABSENT\","
                + "\"servedOn\":\"2026-09-30\",\"startEvent\":\"NOTIFICATION\",\"proofDocumentId\":\"" + proof + "\"},"
                + "{\"attendance\":\"PRESENT\",\"startEvent\":\"JUDGMENT_DATE\"}]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].attendance").value("PRESENT"))
                .andExpect(jsonPath("$[1].servedOn").value("2026-09-30"))
                .andExpect(jsonPath("$[1].proofFileName").value("f.pdf"));
        assertThat(count("select count(*) from judgment_attendance")).isEqualTo(3);
        assertThatThrownBy(() -> jdbc.update("update judgment_attendance set attendance = 'PRESENT'"))
                .hasMessageContaining("append-only");

        // A party that leaves the case stays on the record of the judgment.
        jdbc.update("delete from case_party where id = ?", opponent);
        get(everything(), url).andExpect(jsonPath("$.length()").value(2)).andExpect(jsonPath("$[1].former").value(true))
                .andExpect(jsonPath("$[1].partyName").value("SYNTH-OPPONENT"));
    }

    @Test
    void attendanceRefusesWhatDoesNotFit() throws Exception {
        UUID caseId = newCase();
        party(caseId, "SYNTH-AUTHORITY");
        UUID judgment = judgment(firstInstance(caseId), "2026-09-28");
        UUID party = jdbc.queryForObject("select id from case_party where case_id = ?", UUID.class, caseId);
        String url = "/api/v1/judgments/" + judgment + "/attendance";
        String entry = "{\"entries\":[{\"casePartyId\":\"" + party + "\",";

        post(everything(), url, entry + "\"servedOn\":\"2026-09-27\"}]}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("entries[0].servedOn"));
        post(everything(), url, entry + "\"startEvent\":\"OTHER\"}]}").andExpect(status().isBadRequest());
        post(everything(), url, "{\"entries\":[{\"casePartyId\":\"" + party + "\"}]}").andExpect(status().isBadRequest());
        post(everything(), url, "{\"entries\":[{\"attendance\":\"PRESENT\"}]}").andExpect(status().isBadRequest());
        post(everything(), url, entry + "\"proofDocumentId\":\"" + document(newCase(), "elsewhere") + "\"}]}")
                .andExpect(status().isBadRequest());
        post(viewerOf(UUID.randomUUID()), url, entry + "\"attendance\":\"PRESENT\"}]}").andExpect(status().isForbidden());
        get(outsider(UUID.randomUUID()), url).andExpect(status().isNotFound());
        assertThat(count("select count(*) from judgment_attendance")).isZero();
    }
}
