package com.lawdesk.proceedings;

import static com.lawdesk.security.TestActors.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.jayway.jsonpath.JsonPath;
import com.lawdesk.security.Permission;

/** A proceeding may name the judicial circuit that hears it; the choice is kept, validated and optional. */
class ProceedingCircuitApiTest extends JudicialApiTestSupport {

    private UUID circuit(UUID court, String type, int number, boolean active) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into court_circuit (id, court_id, natural_key, source_year, source_sheet, source_row, circuit_type,
                    circuit_number, name_ar, venue_hall, sitting_days, search_text, content_hash, active, created_by, updated_by)
                values (?, ?, ?, '2026-2027', 'ورقة', 3, ?, ?, ?, 'قاعة 1', 'الأحد', ?, repeat('a', 64), ?, ?, ?)""",
                id, court, "k-" + id, type, number, "دائرة " + number, "دائرة " + number, active, CLERK, CLERK);
        return id;
    }

    private static String withCircuit(String base, UUID circuit) {
        return base.substring(0, base.lastIndexOf('}')) + ",\"circuitId\":\"" + circuit + "\"}";
    }

    private MockHttpServletRequestBuilder putProceeding(UUID id, String json) {
        return put("/api/v1/proceedings/" + id).with(as(CLERK, "clerk", Permission.PROCEEDING_MANAGE, Permission.ROLE_MANAGE)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json);
    }

    @Test
    void recordsTheChosenCircuitAndAnswersWithItsDetails() throws Exception {
        UUID caseId = createCase("Circuit");
        UUID court = createCourt("FI-C1", "FIRST_INSTANCE");
        UUID circuit = circuit(court, "مدني", 7, true);
        MvcResult result = mvc.perform(postProceeding(caseId,
                        withCircuit(proceeding("FIRST_INSTANCE", court, "10", 2026, "2026-01-05", null), circuit)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.circuit.id").value(circuit.toString()))
                .andExpect(jsonPath("$.circuit.nameAr").value("دائرة 7"))
                .andExpect(jsonPath("$.circuit.venueHall").value("قاعة 1"))
                .andExpect(jsonPath("$.circuit.sittingDays").value("الأحد")).andReturn();
        String id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        mvc.perform(get("/api/v1/proceedings/" + id).with(as(Permission.PROCEEDING_VIEW)))
                .andExpect(jsonPath("$.circuit.id").value(circuit.toString()));
    }

    @Test
    void aProceedingWithoutACircuitStillWorksAndAnswersNull() throws Exception {
        UUID caseId = createCase("No circuit");
        UUID court = createCourt("FI-C2", "FIRST_INSTANCE");
        mvc.perform(postProceeding(caseId, proceeding("FIRST_INSTANCE", court, "11", 2026, "2026-01-05", null)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.circuit").value(Matchers.nullValue()));
    }

    @Test
    void aCircuitOfAnotherCourtOrAnInactiveOneIsRefused() throws Exception {
        UUID caseId = createCase("Mismatch");
        UUID court = createCourt("FI-C3", "FIRST_INSTANCE");
        UUID other = createCourt("FI-C4", "FIRST_INSTANCE");
        mvc.perform(postProceeding(caseId, withCircuit(
                        proceeding("FIRST_INSTANCE", court, "12", 2026, "2026-01-05", null), circuit(other, "مدني", 1, true))))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("CIRCUIT_COURT_MISMATCH"));
        mvc.perform(postProceeding(caseId, withCircuit(
                        proceeding("FIRST_INSTANCE", court, "12", 2026, "2026-01-05", null), circuit(court, "مدني", 2, false))))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("CIRCUIT_INACTIVE"));
        mvc.perform(postProceeding(caseId, withCircuit(
                        proceeding("FIRST_INSTANCE", court, "12", 2026, "2026-01-05", null), UUID.randomUUID())))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("select count(*) from proceeding", Integer.class)).isZero();
    }

    @Test
    void editingKeepsTheCircuitUnlessTheClientChangesOrClearsIt() throws Exception {
        UUID caseId = createCase("Edit");
        UUID court = createCourt("FI-C5", "FIRST_INSTANCE");
        UUID first = circuit(court, "مدني", 1, true);
        UUID second = circuit(court, "مدني", 2, true);
        UUID id = recordProceeding(caseId,
                withCircuit(proceeding("FIRST_INSTANCE", court, "13", 2026, "2026-01-05", null), first));
        // Older client or form without the field: the circuit is kept.
        mvc.perform(putProceeding(id, """
                        {"courtId":"%s","courtCaseNumber":"14","courtCaseYear":2026,"filingDate":"2026-01-06","version":0}"""
                        .formatted(court)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.circuit.id").value(first.toString()));
        mvc.perform(putProceeding(id, """
                        {"courtId":"%s","courtCaseNumber":"14","courtCaseYear":2026,"filingDate":"2026-01-06",
                         "circuitId":"%s","version":1}""".formatted(court, second)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.circuit.id").value(second.toString()));
        mvc.perform(putProceeding(id, """
                        {"courtId":"%s","courtCaseNumber":"14","courtCaseYear":2026,"filingDate":"2026-01-06",
                         "clearCircuit":true,"version":2}""".formatted(court)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.circuit").value(Matchers.nullValue()));
        assertThat(jdbc.queryForObject("select count(*) from proceeding_circuit", Integer.class)).isZero();
    }

    @Test
    void movingToAnotherCourtWithoutChoosingANewCircuitIsRefusedInsteadOfKeepingAStaleOne() throws Exception {
        UUID caseId = createCase("Move");
        UUID court = createCourt("FI-C6", "FIRST_INSTANCE");
        UUID other = createCourt("FI-C7", "FIRST_INSTANCE");
        UUID id = recordProceeding(caseId, withCircuit(
                proceeding("FIRST_INSTANCE", court, "15", 2026, "2026-01-05", null), circuit(court, "مدني", 1, true)));
        String move = """
                {"courtId":"%s","courtCaseNumber":"15","courtCaseYear":2026,"filingDate":"2026-01-05",%s"version":0}""";
        mvc.perform(putProceeding(id, move.formatted(other, "")))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("CIRCUIT_COURT_MISMATCH"));
        mvc.perform(putProceeding(id, move.formatted(other, "\"clearCircuit\":true,")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.circuit").value(Matchers.nullValue()));
    }

    @Test
    void anInactiveCircuitAlreadyChosenStaysOnTheProceeding() throws Exception {
        UUID caseId = createCase("Retired");
        UUID court = createCourt("FI-C8", "FIRST_INSTANCE");
        UUID circuit = circuit(court, "مدني", 1, true);
        UUID id = recordProceeding(caseId,
                withCircuit(proceeding("FIRST_INSTANCE", court, "16", 2026, "2026-01-05", null), circuit));
        jdbc.update("update court_circuit set active = false where id = ?", circuit);
        mvc.perform(putProceeding(id, """
                        {"courtId":"%s","courtCaseNumber":"17","courtCaseYear":2026,"filingDate":"2026-01-05",
                         "circuitId":"%s","version":0}""".formatted(court, circuit)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.circuit.id").value(circuit.toString()));
    }
}
