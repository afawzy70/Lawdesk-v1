package com.lawdesk.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** LD-060: registering a case may name the judicial circuit of the first-instance court. */
class IntakeCircuitApiTest extends GovernmentIntakeTestSupport {

    private static final UUID REGISTRAR_ID = UUID.fromString("00000000-0000-4000-8000-0000000000c1");

    @AfterEach
    void removeCircuits() {
        jdbc.update("delete from proceeding_circuit");
        jdbc.update("delete from proceeding");
        jdbc.update("delete from court_circuit");
    }

    private UUID circuit(UUID court) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into court_circuit (id, court_id, natural_key, source_year, source_sheet, source_row, circuit_type,
                    circuit_number, name_ar, search_text, content_hash, created_by, updated_by)
                values (?, ?, ?, '2026-2027', 'ورقة', 3, 'مدني', 1, 'دائرة', 'دائرة', repeat('a', 64), ?, ?)""",
                id, court, "k-" + id, REGISTRAR_ID, REGISTRAR_ID);
        return id;
    }

    private static String withCircuit(String json, UUID circuit) {
        return json.replace("\"filingDate\":\"2026-01-12\"", "\"filingDate\":\"2026-01-12\",\"circuitId\":\"" + circuit + "\"");
    }

    @Test
    void theChosenCircuitIsRecordedWithTheFirstInstanceProceeding() throws Exception {
        UUID court = firstInstanceCourt();
        UUID circuit = circuit(court);
        mvc.perform(register(registrar(REGISTRAR_ID), withCircuit(intake(court, member("S"), null), circuit)))
                .andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("select circuit_id from proceeding_circuit", UUID.class)).isEqualTo(circuit);
    }

    @Test
    void aCircuitOfAnotherCourtRefusesTheWholeRegistration() throws Exception {
        UUID court = firstInstanceCourt();
        UUID foreign = circuit(firstInstanceCourt());
        mvc.perform(register(registrar(REGISTRAR_ID), withCircuit(intake(court, member("S"), null), foreign)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("CIRCUIT_COURT_MISMATCH"));
        assertThat(count("select count(*) from legal_case")).isZero();
        assertThat(count("select count(*) from proceeding_circuit")).isZero();
    }

    @Test
    void registrationWithoutACircuitIsUnchanged() throws Exception {
        mvc.perform(register(registrar(REGISTRAR_ID), intake(firstInstanceCourt(), member("S"), null)))
                .andExpect(status().isCreated());
        assertThat(count("select count(*) from proceeding_circuit")).isZero();
    }
}
