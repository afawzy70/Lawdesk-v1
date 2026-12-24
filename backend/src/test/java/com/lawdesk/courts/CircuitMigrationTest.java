package com.lawdesk.courts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.lawdesk.platform.PostgresTestSupport;

/**
 * LD-060 migration (V960): applied to a database that already holds courts, cases and proceedings it is purely additive
 * (existing rows are byte-identical, the new tables start empty), a second run applies nothing, and a previous release
 * keeps working on the schema once circuits exist (application rollback leaves the new tables in place, unused).
 */
@SpringBootTest
class CircuitMigrationTest extends PostgresTestSupport {

    @Autowired
    private Flyway flyway;

    private Flyway configured(DataSource database, MigrationVersion target) {
        var builder = Flyway.configure().configuration(flyway.getConfiguration()).dataSource(database)
                .locations("classpath:db/migration");
        return (target == null ? builder : builder.target(target)).load();
    }

    @Test
    void existingCourtsAndProceedingsAreUntouchedAndTheNewTablesStartEmpty() {
        DataSource database = freshDatabase();
        configured(database, MigrationVersion.fromVersion("900")).migrate();
        JdbcTemplate jdbc = new JdbcTemplate(database);
        UUID court = jdbc.queryForObject("""
                insert into court (code, name_ar, name_en, level, governorate, created_by, updated_by)
                values ('OWN-1', 'محكمة قائمة', 'Existing court', 'FIRST_INSTANCE', 'حولي', gen_random_uuid(), gen_random_uuid())
                returning id""", UUID.class);
        UUID caseId = jdbc.queryForObject("""
                insert into legal_case (reference_no, title, case_type, opened_on, created_by, updated_by)
                values ('LD-2025-00001', 'Existing case', 'CIVIL', date '2025-01-01', gen_random_uuid(), gen_random_uuid())
                returning id""", UUID.class);
        jdbc.update("""
                insert into proceeding (case_id, stage, court_id, court_case_number, court_case_year, filing_date,
                                        created_by, updated_by)
                values (?, 'FIRST_INSTANCE', ?, '77', 2025, date '2025-02-01', gen_random_uuid(), gen_random_uuid())""",
                caseId, court);
        List<Map<String, Object>> courts = jdbc.queryForList("select * from court order by id");
        // LD-076 (V973) adds the empty authority_capacities column to proceeding; every earlier column must stay as it was.
        List<Map<String, Object>> proceedings = jdbc.queryForList("select to_jsonb(p) - 'authority_capacities' - 'earlier_stages_unrecorded' as row from proceeding p order by id");

        var result = configured(database, null).migrate();

        assertThat(result.success).isTrue();
        assertThat(jdbc.queryForList("select * from court order by id")).isEqualTo(courts);
        assertThat(jdbc.queryForList("select to_jsonb(p) - 'authority_capacities' - 'earlier_stages_unrecorded' as row from proceeding p order by id")).isEqualTo(proceedings);
        for (String table : List.of("court_circuit", "court_circuit_import_run", "proceeding_circuit")) {
            assertThat(jdbc.queryForObject("select count(*) from " + table, Integer.class)).isZero();
        }
        // Nothing is left to apply the second time.
        assertThat(configured(database, null).migrate().migrationsExecuted).isZero();
    }

    @Test
    void aPreviousReleaseKeepsWorkingOnceCircuitsExistAndTheDatabaseRefusesACircuitOfAnotherCourt() {
        DataSource database = freshDatabase();
        configured(database, null).migrate();
        JdbcTemplate jdbc = new JdbcTemplate(database);
        UUID actor = UUID.randomUUID();
        UUID court = jdbc.queryForObject("""
                insert into court (code, name_ar, name_en, level, created_by, updated_by)
                values ('CA-1', 'أ', 'A', 'FIRST_INSTANCE', ?, ?) returning id""", UUID.class, actor, actor);
        UUID other = jdbc.queryForObject("""
                insert into court (code, name_ar, name_en, level, created_by, updated_by)
                values ('CB-1', 'ب', 'B', 'FIRST_INSTANCE', ?, ?) returning id""", UUID.class, actor, actor);
        UUID caseId = jdbc.queryForObject("""
                insert into legal_case (reference_no, title, case_type, opened_on, created_by, updated_by)
                values ('LD-2025-00002', 'Case', 'CIVIL', date '2025-01-01', ?, ?) returning id""", UUID.class, actor, actor);
        UUID proceeding = jdbc.queryForObject("""
                insert into proceeding (case_id, stage, court_id, court_case_number, court_case_year, filing_date,
                                        created_by, updated_by)
                values (?, 'FIRST_INSTANCE', ?, '1', 2025, date '2025-02-01', ?, ?) returning id""", UUID.class, caseId,
                court, actor, actor);
        UUID circuit = jdbc.queryForObject(circuitInsert(), UUID.class, court, "k1", actor, actor);
        UUID foreign = jdbc.queryForObject(circuitInsert(), UUID.class, other, "k2", actor, actor);
        jdbc.update("insert into proceeding_circuit (proceeding_id, circuit_id, created_by) values (?, ?, ?)", proceeding,
                circuit, actor);

        // What the previous release does with courts and proceedings still works.
        assertThat(jdbc.update("update court set name_en = 'Renamed', version = version + 1 where id = ?", court)).isEqualTo(1);
        assertThat(jdbc.update("update proceeding set court_case_number = '2', version = version + 1 where id = ?",
                proceeding)).isEqualTo(1);
        // The database itself refuses a circuit of another court.
        assertThatThrownBy(() -> jdbc.update("update proceeding_circuit set circuit_id = ? where proceeding_id = ?", foreign,
                proceeding)).isInstanceOf(DataAccessException.class).hasMessageContaining("another court");
    }

    private static String circuitInsert() {
        return """
                insert into court_circuit (court_id, natural_key, source_year, source_sheet, source_row, circuit_type,
                    circuit_number, name_ar, search_text, content_hash, created_by, updated_by)
                values (?, ?, '2026-2027', 'ورقة', 3, 'مدني', 1, 'دائرة', 'دائرة', repeat('a', 64), ?, ?) returning id""";
    }
}
