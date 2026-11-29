package com.lawdesk.courts;

import static com.lawdesk.security.TestActors.as;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;
import com.lawdesk.platform.PostgresTestSupport;
import com.lawdesk.security.Permission;

/**
 * Shared helpers for the circuit tests: import of the owner-supplied dataset of Kuwait courts and judicial circuits (2026–2027): dry run, reconciliation,
 * idempotence, conflicts, rejections, permissions and audit. The fixture is synthetic: the real workbook is private.
 */
@SpringBootTest
@AutoConfigureMockMvc
abstract class CircuitTestSupport extends PostgresTestSupport {

    static final String IMPORTS = "/api/v1/court-circuit-imports";
    static final String YEAR = "2026-2027";
    static final String HEADER = "source_sheet,source_row,seq,circuit_type,circuit_number,name_ar,location,venue_hall,"
            + "sitting_days,formation,member_count,notes\n";
    static final String FIRST = "الكلية وجزئياتها";
    static final String APPEAL = "الاستئناف";
    static final String CASSATION = "التمييز";
    static final UUID MANAGER = UUID.fromString("00000000-0000-4000-8000-0000000000aa");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @AfterEach
    void clean() {
        jdbc.update("delete from proceeding_circuit");
        jdbc.update("delete from court_circuit");
        jdbc.update("delete from court_circuit_import_run");
        jdbc.update("delete from court");
    }

    static byte[] fixture() throws IOException {
        return new ClassPathResource("courts/circuits-synthetic.csv").getContentAsByteArray();
    }

    ResultActions upload(byte[] csv, boolean dryRun, String dryRunId, String mapping, com.lawdesk.security.Permission... p)
            throws Exception {
        var request = multipart(IMPORTS)
                .file(new MockMultipartFile("file", "circuits.csv", "text/csv", csv))
                .param("sourceYear", YEAR).param("dryRun", String.valueOf(dryRun))
                .with(as(MANAGER, "manager", p.length == 0 ? new Permission[] {Permission.COURT_MANAGE} : p))
                .with(csrf());
        if (dryRunId != null) {
            request.param("dryRunId", dryRunId);
        }
        if (mapping != null) {
            request.param("mapping", mapping);
        }
        return mvc.perform(request);
    }

    String dryRun(byte[] csv) throws Exception {
        MvcResult result = upload(csv, true, null, null).andExpect(status().isOk()).andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    MvcResult apply(byte[] csv) throws Exception {
        String dry = dryRun(csv);
        return upload(csv, false, dry, null).andExpect(status().isOk()).andReturn();
    }

    int count(String table) {
        Integer n = jdbc.queryForObject("select count(*) from " + table, Integer.class);
        return n == null ? 0 : n;
    }

    static byte[] csv(String... lines) {
        return (HEADER + String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8);
    }
}
