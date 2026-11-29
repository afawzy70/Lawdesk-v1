package com.lawdesk.courts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import com.jayway.jsonpath.JsonPath;

/**
 * Runs the private dataset (never committed) through the importer: set LAWDESK_COURTS_DATASET to the CSV made by
 * tools/courts/xlsx_to_csv.py. Skipped when it is not set, so CI uses the synthetic fixture only.
 */
@EnabledIfEnvironmentVariable(named = "LAWDESK_COURTS_DATASET", matches = ".+")
class CircuitRealDatasetTest extends CircuitTestSupport {

    @Test
    void allEightHundredFiftyThreeRowsAreValidatedImportedOnceAndNeverMerged() throws Exception {
        byte[] csv = Files.readAllBytes(Path.of(System.getenv("LAWDESK_COURTS_DATASET")));
        String dry = upload(csv, true, null, null).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat((Integer) JsonPath.read(dry, "$.totalRows")).isEqualTo(853);
        assertThat((Integer) JsonPath.read(dry, "$.circuits.rejected")).isZero();
        assertThat((Integer) JsonPath.read(dry, "$.circuits.conflicted")).isZero();
        assertThat((Integer) JsonPath.read(dry, "$.circuits.inserted")).isEqualTo(853);

        String applied = apply(csv).getResponse().getContentAsString();
        assertThat((Integer) JsonPath.read(applied, "$.circuits.inserted")).isEqualTo(853);
        assertThat((Integer) JsonPath.read(applied, "$.courts.created")).isEqualTo(3);
        assertThat(count("court")).isEqualTo(3);
        assertThat(count("court_circuit")).isEqualTo(853);
        assertThat(jdbc.queryForObject("select count(distinct natural_key) from court_circuit", Integer.class))
                .isEqualTo(853);
        assertThat(jdbc.queryForObject("select count(*) from court_circuit where source_sheet = ?", Integer.class, FIRST))
                .isEqualTo(710);
        assertThat(jdbc.queryForObject("select count(*) from court_circuit where source_sheet = ?", Integer.class, APPEAL))
                .isEqualTo(124);
        assertThat(jdbc.queryForObject("select count(*) from court_circuit where source_sheet = ?", Integer.class,
                CASSATION)).isEqualTo(19);
        // Circuits that merely share a type and number stay separate rows.
        assertThat(jdbc.queryForObject("""
                select count(*) from (select 1 from court_circuit group by court_id, circuit_type, circuit_number
                having count(*) > 1) g""", Integer.class)).isGreaterThanOrEqualTo(100);
        // Missing values stay unknown: nothing is invented.
        assertThat(jdbc.queryForObject("select count(*) from court_circuit where venue_hall is null", Integer.class))
                .isGreaterThan(700);
        assertThat(jdbc.queryForObject("select count(*) from court_circuit where governorate is null and location_ar is null",
                Integer.class)).isZero();

        String again = apply(csv).getResponse().getContentAsString();
        assertThat((Integer) JsonPath.read(again, "$.circuits.unchanged")).isEqualTo(853);
        assertThat((Integer) JsonPath.read(again, "$.circuits.inserted")).isZero();
        assertThat(count("court_circuit")).isEqualTo(853);
        assertThat(count("court")).isEqualTo(3);
    }
}
