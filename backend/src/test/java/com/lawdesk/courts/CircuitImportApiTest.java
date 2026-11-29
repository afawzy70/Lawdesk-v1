package com.lawdesk.courts;

import static com.lawdesk.security.TestActors.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

import com.jayway.jsonpath.JsonPath;
import com.lawdesk.security.Permission;

/** Dry run, apply, reconciliation, idempotence, conflicts, rejections, permissions and audit of the import. */
class CircuitImportApiTest extends CircuitTestSupport {

    // dry run

    @Test
    void aDryRunReportsEveryRowAndWritesNoCourtOrCircuit() throws Exception {
        upload(fixture(), true, null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("DRY_RUN"))
                .andExpect(jsonPath("$.totalRows").value(14))
                .andExpect(jsonPath("$.circuits.inserted").value(14))
                .andExpect(jsonPath("$.circuits.updated").value(0))
                .andExpect(jsonPath("$.circuits.unchanged").value(0))
                .andExpect(jsonPath("$.circuits.conflicted").value(0))
                .andExpect(jsonPath("$.circuits.rejected").value(0))
                .andExpect(jsonPath("$.courts.created").value(3))
                .andExpect(jsonPath("$.courts.matched").value(0))
                .andExpect(jsonPath("$.fileSha256").value(Matchers.matchesPattern("[0-9a-f]{64}")));
        assertThat(count("court")).isZero();
        assertThat(count("court_circuit")).isZero();
        assertThat(count("court_circuit_import_run")).isEqualTo(1);
    }

    @Test
    void applyingWithoutAMatchingDryRunIsRefused() throws Exception {
        upload(fixture(), false, null, null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("DRY_RUN_REQUIRED"));
        String dry = dryRun(fixture());
        byte[] other = csv(FIRST + ",3,1,الجنح,1,جنح,عامة (دون محافظة في الكشف),,الأحد,قاضٍ فرد,1,");
        upload(other, false, dry, null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("DRY_RUN_REQUIRED"));
        assertThat(count("court_circuit")).isZero();
    }

    // apply

    @Test
    void appliesAllRowsUnderThreeCourtsAndKeepsEveryCircuitDistinct() throws Exception {
        MvcResult result = apply(fixture());
        String body = result.getResponse().getContentAsString();
        assertThat((Integer) JsonPath.read(body, "$.circuits.inserted")).isEqualTo(14);
        assertThat((Integer) JsonPath.read(body, "$.courts.created")).isEqualTo(3);
        assertThat(count("court")).isEqualTo(3);
        assertThat(count("court_circuit")).isEqualTo(14);
        assertThat(jdbc.queryForList("select level from court order by level"))
                .extracting(r -> r.get("level")).containsExactly("APPEAL", "CASSATION", "FIRST_INSTANCE");
        // Each circuit sits under the court of its worksheet.
        assertThat(jdbc.queryForObject("""
                select count(*) from court_circuit c join court k on k.id = c.court_id
                where (c.source_sheet = ? and k.level = 'FIRST_INSTANCE') or (c.source_sheet = ? and k.level = 'APPEAL')
                   or (c.source_sheet = ? and k.level = 'CASSATION')""", Integer.class, FIRST, APPEAL, CASSATION))
                .isEqualTo(14);
        // Same type and number, different location: two circuits, never merged.
        assertThat(jdbc.queryForObject("""
                select count(*) from court_circuit where source_sheet = ? and circuit_type = 'أسرة' and circuit_number = 1""",
                Integer.class, APPEAL)).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                select count(*) from court_circuit where source_sheet = ? and circuit_type = 'الجنح' and circuit_number = 1""",
                Integer.class, FIRST)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(distinct natural_key) from court_circuit", Integer.class)).isEqualTo(14);
    }

    @Test
    void keepsSourceWordingProvenanceAndLeavesMissingValuesUnknown() throws Exception {
        apply(fixture());
        var row = jdbc.queryForMap("""
                select * from court_circuit where source_sheet = ? and source_row = 3""", APPEAL);
        assertThat(row.get("name_ar")).isEqualTo("الدائرة الجزائية الأولي");
        assertThat(row.get("venue_hall")).isEqualTo("قصر العدل الجديد - قاعة 102 - الدور 13");
        assertThat(row.get("sitting_days")).isEqualTo("الأحد 9:30 ص + الاثنين 9:30 ص");
        assertThat(row.get("notes")).isEqualTo("تنظر طلبات رد الإعتبار في نفس أيام الانعقاد");
        assertThat(row.get("governorate")).isEqualTo("العاصمة");
        assertThat(row.get("source_year")).isEqualTo(YEAR);
        assertThat(row.get("source_row")).isEqualTo(3);
        assertThat(row.get("bench_formation")).isEqualTo("هيئة");
        assertThat(row.get("member_count")).isEqualTo(3);
        var plain = jdbc.queryForMap("select * from court_circuit where source_sheet = ? and source_row = 3", FIRST);
        assertThat(plain.get("venue_hall")).isNull();
        assertThat(plain.get("notes")).isNull();
        // "general, no governorate in the list" is kept as written and is not guessed into a governorate.
        var general = jdbc.queryForMap("select * from court_circuit where source_sheet = ? and source_row = 5", FIRST);
        assertThat(general.get("governorate")).isNull();
        assertThat(general.get("location_ar")).isEqualTo("عامة (دون محافظة في الكشف)");
    }

    @Test
    void importingTwiceCreatesNoDuplicatesAndChangesNothing() throws Exception {
        apply(fixture());
        var before = jdbc.queryForList("select id, updated_at, version from court_circuit order by id");
        var courtsBefore = jdbc.queryForList("select id, version from court order by id");
        MvcResult second = apply(fixture());
        String body = second.getResponse().getContentAsString();
        assertThat((Integer) JsonPath.read(body, "$.circuits.unchanged")).isEqualTo(14);
        assertThat((Integer) JsonPath.read(body, "$.circuits.inserted")).isZero();
        assertThat((Integer) JsonPath.read(body, "$.courts.matched")).isEqualTo(3);
        assertThat((Integer) JsonPath.read(body, "$.courts.created")).isZero();
        assertThat(count("court_circuit")).isEqualTo(14);
        assertThat(jdbc.queryForList("select id, updated_at, version from court_circuit order by id")).isEqualTo(before);
        assertThat(jdbc.queryForList("select id, version from court order by id")).isEqualTo(courtsBefore);
    }

    @Test
    void aChangedSourceRowIsUpdatedButAnEditedStoredRowIsAConflictAndKeepsItsValue() throws Exception {
        apply(fixture());
        String text = new String(fixture(), StandardCharsets.UTF_8)
                .replace("الأحد 9:30 ص + الاثنين 9:30 ص", "الأحد 10:00 ص")
                .replace("الثلاثاء 11:00 ص", "الثلاثاء 12:00 م");
        // Somebody corrected the second row by hand in the database: the import must not overwrite it.
        jdbc.update("update court_circuit set sitting_days = 'تعديل يدوي' where source_sheet = ? and source_row = 6", APPEAL);
        MvcResult result = apply(text.getBytes(StandardCharsets.UTF_8));
        String body = result.getResponse().getContentAsString();
        assertThat((Integer) JsonPath.read(body, "$.circuits.updated")).isEqualTo(1);
        assertThat((Integer) JsonPath.read(body, "$.circuits.conflicted")).isEqualTo(1);
        assertThat((Integer) JsonPath.read(body, "$.circuits.unchanged")).isEqualTo(12);
        assertThat(jdbc.queryForObject("select sitting_days from court_circuit where source_sheet = ? and source_row = 3",
                String.class, APPEAL)).isEqualTo("الأحد 10:00 ص");
        assertThat(jdbc.queryForObject("select sitting_days from court_circuit where source_sheet = ? and source_row = 6",
                String.class, APPEAL)).isEqualTo("تعديل يدوي");
        assertThat(JsonPath.<List<Integer>>read(body, "$.conflicts[*].sourceRow")).containsExactly(6);
    }

    // reconciliation with existing courts

    @Test
    void anExistingCourtOfTheSameNameAndLevelIsMatchedNotDuplicated() throws Exception {
        UUID existing = UUID.randomUUID();
        jdbc.update("""
                insert into court (id, code, name_ar, name_en, level, created_by, updated_by)
                values (?, 'OWNER-APP', 'محكمة الاستئناف', 'Entered by the owner', 'APPEAL', ?, ?)""", existing, MANAGER, MANAGER);
        String body = apply(fixture()).getResponse().getContentAsString();
        assertThat((Integer) JsonPath.read(body, "$.courts.matched")).isEqualTo(1);
        assertThat((Integer) JsonPath.read(body, "$.courts.created")).isEqualTo(2);
        assertThat(count("court")).isEqualTo(3);
        assertThat(jdbc.queryForObject("select name_en from court where id = ?", String.class, existing))
                .isEqualTo("Entered by the owner");
        assertThat(jdbc.queryForObject("select count(*) from court_circuit where court_id = ?", Integer.class, existing))
                .isEqualTo(4);
    }

    @Test
    void aCodeAlreadyUsedByAnotherCourtIsReportedAsAConflictAndImportsNothingForThatWorksheet() throws Exception {
        jdbc.update("""
                insert into court (code, name_ar, name_en, level, created_by, updated_by)
                values ('KW-CASSATION', 'محكمة أخرى', 'Another court', 'FIRST_INSTANCE', ?, ?)""", MANAGER, MANAGER);
        String body = apply(fixture()).getResponse().getContentAsString();
        assertThat((Integer) JsonPath.read(body, "$.courts.conflicted")).isEqualTo(1);
        assertThat((Integer) JsonPath.read(body, "$.circuits.conflicted")).isEqualTo(3);
        assertThat((Integer) JsonPath.read(body, "$.circuits.inserted")).isEqualTo(11);
        assertThat(jdbc.queryForObject("select count(*) from court_circuit where source_sheet = ?", Integer.class, CASSATION))
                .isZero();
        assertThat(jdbc.queryForObject("select name_ar from court where code = 'KW-CASSATION'", String.class))
                .isEqualTo("محكمة أخرى");
    }

    @Test
    void anExplicitMappingChoosesTheExistingCourtOfAWorksheet() throws Exception {
        UUID chosen = UUID.randomUUID();
        jdbc.update("""
                insert into court (id, code, name_ar, name_en, level, created_by, updated_by)
                values (?, 'OLD-CASS', 'التمييز القديمة', 'Old cassation', 'CASSATION', ?, ?)""", chosen, MANAGER, MANAGER);
        String mapping = "{\"" + CASSATION + "\":\"" + chosen + "\"}";
        byte[] csv = fixture();
        MvcResult dry = upload(csv, true, null, mapping).andExpect(status().isOk()).andReturn();
        String dryId = JsonPath.read(dry.getResponse().getContentAsString(), "$.id");
        upload(csv, false, dryId, mapping).andExpect(status().isOk())
                .andExpect(jsonPath("$.courts.matched").value(1)).andExpect(jsonPath("$.courts.created").value(2));
        assertThat(jdbc.queryForObject("select count(*) from court_circuit where court_id = ?", Integer.class, chosen))
                .isEqualTo(3);
        // A mapping to a court of another level is refused.
        UUID wrong = UUID.randomUUID();
        jdbc.update("""
                insert into court (id, code, name_ar, name_en, level, created_by, updated_by)
                values (?, 'WRONG', 'خطأ', 'Wrong', 'FIRST_INSTANCE', ?, ?)""", wrong, MANAGER, MANAGER);
        upload(csv, true, null, "{\"" + CASSATION + "\":\"" + wrong + "\"}").andExpect(status().isUnprocessableContent());
    }

    // validation

    @Test
    void everyInvalidRowIsRejectedWithItsSourcePositionAndApplyIsRefused() throws Exception {
        byte[] bad = csv(
                FIRST + ",3,1,الجنح,1,جنح,عامة (دون محافظة في الكشف),,الأحد,قاضٍ فرد,1,",
                FIRST + ",4,2,الجنح,1,جنح,عامة (دون محافظة في الكشف),,الأحد,قاضٍ فرد,1,",
                FIRST + ",5,3,الجنح,abc,جنح,عامة,,الأحد,قاضٍ فرد,1,",
                FIRST + ",6,4,الجنح,2,,عامة,,الأحد,قاضٍ فرد,1,",
                "ورقة مجهولة,7,5,الجنح,3,جنح,عامة,,الأحد,قاضٍ فرد,1,",
                FIRST + ",8,6,الجنح,4,جنح,عامة,,الأحد,قاضٍ فرد,0,",
                FIRST + ",9,7,الجنح,5,جنح,عامة,,الأحد,قاضٍ فرد,,");
        MvcResult result = upload(bad, true, null, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRows").value(7))
                .andExpect(jsonPath("$.circuits.rejected").value(5))
                .andExpect(jsonPath("$.circuits.inserted").value(2)).andReturn();
        String body = result.getResponse().getContentAsString();
        assertThat(JsonPath.<List<Integer>>read(body, "$.rejected[*].sourceRow")).containsExactly(4, 5, 6, 7, 8);
        assertThat(JsonPath.<List<String>>read(body, "$.rejected[*].code")).containsExactly("DUPLICATE_CIRCUIT",
                "INVALID_NUMBER", "MISSING_NAME", "UNKNOWN_SHEET", "INVALID_MEMBER_COUNT");
        String dry = JsonPath.read(body, "$.id");
        upload(bad, false, dry, null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("IMPORT_HAS_REJECTED_ROWS"));
        assertThat(count("court_circuit")).isZero();
    }

    @Test
    void aMissingMemberCountStaysUnknown() throws Exception {
        byte[] one = csv(FIRST + ",3,1,الجنح,5,جنح,عامة,,الأحد,قاضٍ فرد,,");
        apply(one);
        assertThat(jdbc.queryForObject("select member_count from court_circuit", Integer.class)).isNull();
    }

    @Test
    void aFileWithoutTheExpectedHeaderIsRefused() throws Exception {
        upload("a,b\n1,2\n".getBytes(StandardCharsets.UTF_8), true, null, null)
                .andExpect(status().isBadRequest());
    }

    // permissions and audit

    @Test
    void onlyCourtManagersImportAndAnonymousCallersAreRefused() throws Exception {
        upload(fixture(), true, null, null, Permission.COURT_VIEW).andExpect(status().isForbidden());
        mvc.perform(multipart(IMPORTS).file(new MockMultipartFile("file", "c.csv", "text/csv", fixture()))
                        .param("sourceYear", YEAR).param("dryRun", "true").with(csrf()))
                .andExpect(status().is4xxClientError());
        mvc.perform(get(IMPORTS).with(as(Permission.COURT_VIEW))).andExpect(status().isForbidden());
        mvc.perform(get(IMPORTS).with(as(Permission.COURT_MANAGE))).andExpect(status().isOk());
    }

    @Test
    void anAppliedImportLeavesAnAuditEventAndAReadableRun() throws Exception {
        MvcResult result = apply(fixture());
        String id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_event where action = 'COURT_CIRCUIT_IMPORT' and target_id = ?
                  and outcome = 'SUCCESS'""", Integer.class, id)).isEqualTo(1);
        mvc.perform(get(IMPORTS + "/" + id).with(as(Permission.COURT_MANAGE)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("APPLY"))
                .andExpect(jsonPath("$.circuits.inserted").value(14));
    }
}
