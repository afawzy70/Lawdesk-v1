package com.lawdesk.courts;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Array;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.api.BusinessRuleException;
import com.lawdesk.api.ConflictException;
import com.lawdesk.api.FieldErrorException;
import com.lawdesk.api.NotFoundException;
import com.lawdesk.audit.AuditLog;
import com.lawdesk.security.ActorRef;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Imports the owner-supplied dataset of courts and judicial circuits. One worksheet stands for one court; each row is
 * a circuit of that court, found again by a natural key that includes the source year, worksheet, type, number,
 * location and name, so repeated numbers never merge two circuits. Nothing is deleted or truncated, an existing court
 * keeps its id and values, and a stored circuit that was edited outside the import is reported as a conflict, not
 * overwritten. A dry run reports exactly what an apply would do; an apply is only accepted for a file whose dry run
 * (same SHA-256, year and mapping) was recorded, and only if the plan is still the same.
 */
@Service
public class CircuitImportService {

    static final int MAX_BYTES = 2 * 1024 * 1024;
    static final int REPORT_LIMIT = 1000;
    private static final Pattern YEAR = Pattern.compile("^[0-9]{4}-[0-9]{4}$");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String LOCK_KEY = "court_circuit_import";

    private final JdbcTemplate jdbc;
    private final AuditLog audit;

    CircuitImportService(JdbcTemplate jdbc, AuditLog audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    // ---- result types -------------------------------------------------------------------------------------------

    public record Problem(int line, String sheet, int sourceRow, String code) {
    }

    public record CourtResult(String sheet, String action, UUID courtId, String code, String reason) {
    }

    public record CourtCounts(int created, int matched, int conflicted, List<CourtResult> items) {
    }

    public record CircuitCounts(int inserted, int updated, int unchanged, int conflicted, int rejected) {
    }

    public record Report(UUID id, String mode, String sourceYear, String fileName, String fileSha256, int totalRows,
            CourtCounts courts, CircuitCounts circuits, List<Problem> rejected, List<Problem> conflicts, UUID dryRunId,
            java.time.Instant createdAt) {
    }

    private record Detail(List<CourtResult> courts, List<Problem> rejected, List<Problem> conflicts) {
    }

    // ---- candidates ---------------------------------------------------------------------------------------------

    private record Candidate(CircuitCsv.Record record, CircuitSheets.Sheet sheet, int sourceRow, Integer seq, String type,
            int number, String name, String location, String governorate, String venue, String days, String formation,
            Integer members, String notes, String key, String hash) {
    }

    private record Existing(UUID id, UUID courtId, String hash, String currentHash, int sourceRow, Integer seq) {
    }

    private enum Action {
        INSERT, UPDATE, UNCHANGED, CONFLICT
    }

    private record Outcome(Candidate row, Action action, UUID existingId, boolean provenanceChanged) {
    }

    private static final class Plan {
        final List<Problem> rejected = new ArrayList<>();
        final List<Problem> conflicts = new ArrayList<>();
        final List<Outcome> outcomes = new ArrayList<>();
        final Map<String, CourtResult> courts = new LinkedHashMap<>();
        int total;
        int inserted;
        int updated;
        int unchanged;
        int conflicted;
    }

    // ---- entry points -------------------------------------------------------------------------------------------

    @Transactional
    public Report run(byte[] file, String fileName, String sourceYear, boolean dryRun, UUID dryRunId,
            String mappingJson, ActorRef actor) {
        if (sourceYear == null || !YEAR.matcher(sourceYear).matches()) {
            throw new FieldErrorException("sourceYear", "Pattern");
        }
        if (file.length == 0 || file.length > MAX_BYTES) {
            throw new FieldErrorException("file", "Size");
        }
        List<CircuitCsv.Record> records = CircuitCsv.parse(file);
        String sha = sha256(file);
        Map<String, UUID> mapping = parseMapping(mappingJson);
        String mappingText = canonical(mapping);
        if (!dryRun) {
            // Applies are serialised; the plan below is computed after the lock, so it cannot go stale under us.
            jdbc.queryForObject("select pg_advisory_xact_lock(hashtext(?))::text", String.class, LOCK_KEY);
        }
        Plan plan = plan(records, sourceYear, mapping);
        if (!dryRun) {
            requireDryRun(dryRunId, sha, sourceYear, mappingText, plan);
        }
        UUID runId = UUID.randomUUID();
        // The run row first: applied circuits point at it.
        Report report = store(runId, dryRun ? "DRY_RUN" : "APPLY", sourceYear, fileName, sha, mappingText, plan,
                dryRun ? null : dryRunId, actor);
        if (!dryRun) {
            apply(plan, runId, sourceYear, actor);
        }
        audit.recordWithChange(dryRun ? "COURT_CIRCUIT_IMPORT_DRY_RUN" : "COURT_CIRCUIT_IMPORT", actor.id(),
                actor.username(), "COURT_CIRCUIT_IMPORT_RUN", runId.toString(),
                "n=%d i=%d u=%d s=%d c=%d r=%d".formatted(plan.total, plan.inserted, plan.updated, plan.unchanged,
                        plan.conflicted, plan.rejected.size()));
        return report;
    }

    @Transactional(readOnly = true)
    public Report get(UUID id) {
        return jdbc.query("select * from court_circuit_import_run where id = ?", (rs, n) -> {
            Detail detail;
            try {
                detail = JSON.readValue(rs.getString("report"), Detail.class);
            } catch (JacksonException e) {
                throw new IllegalStateException("stored import report is unreadable", e);
            }
            return new Report(rs.getObject("id", UUID.class), rs.getString("mode"), rs.getString("source_year"),
                    rs.getString("file_name"), rs.getString("file_sha256"), rs.getInt("total_rows"),
                    new CourtCounts(rs.getInt("courts_created"), rs.getInt("courts_matched"),
                            rs.getInt("courts_conflicted"), detail.courts()),
                    new CircuitCounts(rs.getInt("circuits_inserted"), rs.getInt("circuits_updated"),
                            rs.getInt("circuits_unchanged"), rs.getInt("circuits_conflicted"),
                            rs.getInt("circuits_rejected")),
                    detail.rejected(), detail.conflicts(), rs.getObject("dry_run_id", UUID.class),
                    rs.getTimestamp("created_at").toInstant());
        }, id).stream().findFirst().orElseThrow(() -> new NotFoundException("court circuit import"));
    }

    @Transactional(readOnly = true)
    public List<Report> list() {
        return jdbc.queryForList("select id from court_circuit_import_run order by created_at desc limit 50",
                UUID.class).stream().map(this::get).toList();
    }

    // ---- planning -----------------------------------------------------------------------------------------------

    private Plan plan(List<CircuitCsv.Record> records, String year, Map<String, UUID> mapping) {
        Plan plan = new Plan();
        plan.total = records.size();
        List<Candidate> candidates = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        for (CircuitCsv.Record record : records) {
            Object parsed = parse(record, year);
            if (parsed instanceof Problem problem) {
                plan.rejected.add(problem);
            } else if (parsed instanceof Candidate candidate) {
                if (keys.add(candidate.key())) {
                    candidates.add(candidate);
                } else {
                    plan.rejected.add(new Problem(record.line(), candidate.sheet().name(), candidate.sourceRow(),
                            "DUPLICATE_CIRCUIT"));
                }
            }
        }
        plan.rejected.sort(java.util.Comparator.comparingInt(Problem::line));
        for (Candidate candidate : candidates) {
            plan.courts.computeIfAbsent(candidate.sheet().name(), s -> resolveCourt(candidate.sheet(), mapping));
        }
        Map<String, Existing> existing = existing(candidates.stream().map(Candidate::key).toList());
        for (Candidate row : candidates) {
            CourtResult court = plan.courts.get(row.sheet().name());
            Outcome outcome = decide(row, court, existing.get(row.key()));
            plan.outcomes.add(outcome);
            switch (outcome.action()) {
                case INSERT -> plan.inserted++;
                case UPDATE -> plan.updated++;
                case UNCHANGED -> plan.unchanged++;
                case CONFLICT -> {
                    plan.conflicted++;
                    plan.conflicts.add(new Problem(row.record().line(), row.sheet().name(), row.sourceRow(),
                            court.action().equals("CONFLICT") ? "COURT_CONFLICT"
                                    : existing.get(row.key()).courtId().equals(court.courtId()) ? "EDITED_SINCE_IMPORT"
                                            : "COURT_CHANGED"));
                }
                default -> throw new IllegalStateException();
            }
        }
        plan.conflicts.sort(java.util.Comparator.comparingInt(Problem::line));
        return plan;
    }

    private Outcome decide(Candidate row, CourtResult court, Existing stored) {
        if (court.action().equals("CONFLICT")) {
            return new Outcome(row, Action.CONFLICT, stored == null ? null : stored.id(), false);
        }
        if (stored == null) {
            return new Outcome(row, Action.INSERT, null, false);
        }
        boolean provenance = stored.sourceRow() != row.sourceRow() || !java.util.Objects.equals(stored.seq(), row.seq());
        if (court.courtId() != null && !stored.courtId().equals(court.courtId())) {
            return new Outcome(row, Action.CONFLICT, stored.id(), false);
        }
        if (!stored.currentHash().equals(stored.hash())) {
            // Edited outside the import: only harmless if the file says the same as the edited row.
            return row.hash().equals(stored.currentHash())
                    ? new Outcome(row, Action.UNCHANGED, stored.id(), provenance)
                    : new Outcome(row, Action.CONFLICT, stored.id(), false);
        }
        return row.hash().equals(stored.hash()) ? new Outcome(row, Action.UNCHANGED, stored.id(), provenance)
                : new Outcome(row, Action.UPDATE, stored.id(), provenance);
    }

    private CourtResult resolveCourt(CircuitSheets.Sheet sheet, Map<String, UUID> mapping) {
        UUID chosen = mapping.get(sheet.name());
        if (chosen != null) {
            return new CourtResult(sheet.name(), "MATCH", chosen,
                    jdbc.queryForObject("select code from court where id = ?", String.class, chosen), "MAPPING");
        }
        String wanted = ArabicText.normalize(sheet.courtNameAr());
        List<Map<String, Object>> sameName = jdbc.queryForList("select id, code, name_ar from court where level = ?",
                sheet.level().name()).stream()
                .filter(c -> ArabicText.normalize((String) c.get("name_ar")).equals(wanted)).toList();
        if (sameName.size() == 1) {
            return new CourtResult(sheet.name(), "MATCH", (UUID) sameName.get(0).get("id"),
                    (String) sameName.get(0).get("code"), "SAME_NAME_AND_LEVEL");
        }
        if (sameName.size() > 1) {
            return new CourtResult(sheet.name(), "CONFLICT", null, sheet.code(), "COURT_AMBIGUOUS");
        }
        Integer used = jdbc.queryForObject("select count(*) from court where code = ?", Integer.class, sheet.code());
        if (used != null && used > 0) {
            return new CourtResult(sheet.name(), "CONFLICT", null, sheet.code(), "CODE_IN_USE");
        }
        return new CourtResult(sheet.name(), "CREATE", null, sheet.code(), "NEW");
    }

    private Map<String, UUID> parseMapping(String json) {
        Map<String, UUID> mapping = new TreeMap<>();
        if (json == null || json.isBlank()) {
            return mapping;
        }
        try {
            Map<String, String> raw = JSON.readValue(json, new TypeReference<Map<String, String>>() {
            });
            for (Map.Entry<String, String> entry : raw.entrySet()) {
                CircuitSheets.Sheet sheet = CircuitSheets.byName(entry.getKey())
                        .orElseThrow(() -> new BusinessRuleException("INVALID_MAPPING", "unknown worksheet"));
                UUID id = UUID.fromString(entry.getValue());
                String level = jdbc.query("select level from court where id = ?", (rs, n) -> rs.getString(1), id)
                        .stream().findFirst()
                        .orElseThrow(() -> new BusinessRuleException("INVALID_MAPPING", "unknown court"));
                if (!level.equals(sheet.level().name())) {
                    throw new BusinessRuleException("INVALID_MAPPING", "the court is of another level");
                }
                mapping.put(entry.getKey(), id);
            }
        } catch (JacksonException | IllegalArgumentException e) {
            throw new BusinessRuleException("INVALID_MAPPING", "the mapping is not a worksheet-to-court-id object");
        }
        return mapping;
    }

    private static String canonical(Map<String, UUID> mapping) {
        try {
            return JSON.writeValueAsString(new TreeMap<>(mapping));
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
    }

    private void requireDryRun(UUID dryRunId, String sha, String year, String mapping, Plan plan) {
        if (dryRunId == null) {
            throw new BusinessRuleException("DRY_RUN_REQUIRED", "apply needs the id of a dry run of the same file");
        }
        Map<String, Object> run = jdbc.queryForList("""
                select * from court_circuit_import_run where id = ? and mode = 'DRY_RUN'""", dryRunId).stream()
                .findFirst().orElseThrow(() -> new BusinessRuleException("DRY_RUN_REQUIRED", "unknown dry run"));
        if (!sha.equals(run.get("file_sha256")) || !year.equals(run.get("source_year"))
                || !mapping.equals(run.get("mapping"))) {
            throw new BusinessRuleException("DRY_RUN_REQUIRED", "the dry run belongs to another file, year or mapping");
        }
        if (!plan.rejected.isEmpty()) {
            throw new BusinessRuleException("IMPORT_HAS_REJECTED_ROWS", plan.rejected.size() + " rows are invalid");
        }
        int created = (int) plan.courts.values().stream().filter(c -> c.action().equals("CREATE")).count();
        if (plan.inserted != (int) run.get("circuits_inserted") || plan.updated != (int) run.get("circuits_updated")
                || plan.unchanged != (int) run.get("circuits_unchanged")
                || plan.conflicted != (int) run.get("circuits_conflicted")
                || created != (int) run.get("courts_created")) {
            throw new ConflictException("the data changed since the dry run; run it again");
        }
    }

    // ---- apply --------------------------------------------------------------------------------------------------

    private void apply(Plan plan, UUID runId, String year, ActorRef actor) {
        Map<String, UUID> courtIds = new HashMap<>();
        for (CourtResult court : plan.courts.values()) {
            if (court.action().equals("CREATE")) {
                CircuitSheets.Sheet sheet = CircuitSheets.byName(court.sheet()).orElseThrow();
                UUID id = UUID.randomUUID();
                jdbc.update("""
                        insert into court (id, code, name_ar, name_en, level, created_by, updated_by)
                        values (?, ?, ?, ?, ?, ?, ?)""", id, sheet.code(), sheet.courtNameAr(), sheet.courtNameEn(),
                        sheet.level().name(), actor.id(), actor.id());
                courtIds.put(court.sheet(), id);
            } else if (court.courtId() != null) {
                courtIds.put(court.sheet(), court.courtId());
            }
        }
        for (Outcome outcome : plan.outcomes) {
            Candidate r = outcome.row();
            switch (outcome.action()) {
                case INSERT -> jdbc.update("""
                        insert into court_circuit (court_id, natural_key, source_year, source_sheet, source_row, source_seq,
                            circuit_type, circuit_number, name_ar, location_ar, governorate, venue_hall, sitting_days,
                            bench_formation, member_count, notes, search_text, content_hash, last_import_run_id,
                            created_by, updated_by)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                        courtIds.get(r.sheet().name()), r.key(), year, r.sheet().name(), r.sourceRow(), r.seq(), r.type(),
                        r.number(), r.name(), r.location(), r.governorate(), r.venue(), r.days(), r.formation(),
                        r.members(), r.notes(), searchText(r), r.hash(), runId, actor.id(), actor.id());
                case UPDATE -> jdbc.update("""
                        update court_circuit set source_row = ?, source_seq = ?, circuit_type = ?, circuit_number = ?,
                            name_ar = ?, location_ar = ?, governorate = ?, venue_hall = ?, sitting_days = ?,
                            bench_formation = ?, member_count = ?, notes = ?, search_text = ?, content_hash = ?,
                            last_import_run_id = ?, version = version + 1, updated_at = now(), updated_by = ?
                        where id = ?""", r.sourceRow(), r.seq(), r.type(), r.number(), r.name(), r.location(),
                        r.governorate(), r.venue(), r.days(), r.formation(), r.members(), r.notes(), searchText(r),
                        r.hash(), runId, actor.id(), outcome.existingId());
                case UNCHANGED -> {
                    if (outcome.provenanceChanged()) {
                        jdbc.update("update court_circuit set source_row = ?, source_seq = ? where id = ?", r.sourceRow(),
                                r.seq(), outcome.existingId());
                    }
                }
                case CONFLICT -> {
                }
                default -> throw new IllegalStateException();
            }
        }
    }

    private Report store(UUID id, String mode, String year, String fileName, String sha, String mapping, Plan plan,
            UUID dryRunId, ActorRef actor) {
        int created = (int) plan.courts.values().stream().filter(c -> c.action().equals("CREATE")).count();
        int matched = (int) plan.courts.values().stream().filter(c -> c.action().equals("MATCH")).count();
        int conflicted = (int) plan.courts.values().stream().filter(c -> c.action().equals("CONFLICT")).count();
        List<CourtResult> items = List.copyOf(plan.courts.values());
        List<Problem> rejected = plan.rejected.stream().limit(REPORT_LIMIT).toList();
        List<Problem> conflicts = plan.conflicts.stream().limit(REPORT_LIMIT).toList();
        String detail;
        try {
            detail = JSON.writeValueAsString(new Detail(items, rejected, conflicts));
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
        jdbc.update("""
                insert into court_circuit_import_run (id, mode, source_year, file_name, file_sha256, mapping, total_rows,
                    circuits_inserted, circuits_updated, circuits_unchanged, circuits_conflicted, circuits_rejected,
                    courts_created, courts_matched, courts_conflicted, dry_run_id, report, actor_id, actor_username)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", id, mode, year, trim(fileName, 255),
                sha, mapping, plan.total, plan.inserted, plan.updated, plan.unchanged, plan.conflicted,
                plan.rejected.size(), created, matched, conflicted, dryRunId, detail, actor.id(),
                trim(actor.username(), 64));
        return new Report(id, mode, year, fileName, sha, plan.total, new CourtCounts(created, matched, conflicted, items),
                new CircuitCounts(plan.inserted, plan.updated, plan.unchanged, plan.conflicted, plan.rejected.size()),
                rejected, conflicts, dryRunId, java.time.Instant.now());
    }

    private static String trim(String value, int max) {
        return value == null ? null : value.length() <= max ? value : value.substring(0, max);
    }

    // ---- row parsing --------------------------------------------------------------------------------------------

    private Object parse(CircuitCsv.Record record, String year) {
        String sheetName = record.get("source_sheet").strip();
        Optional<CircuitSheets.Sheet> sheet = CircuitSheets.byName(sheetName);
        Integer sourceRow = integer(record.get("source_row"));
        int shownRow = sourceRow == null ? -1 : sourceRow;
        if (sheet.isEmpty()) {
            return new Problem(record.line(), sheetName, shownRow, "UNKNOWN_SHEET");
        }
        if (sourceRow == null || sourceRow < 1) {
            return new Problem(record.line(), sheetName, shownRow, "INVALID_SOURCE_ROW");
        }
        String type = text(record.get("circuit_type"));
        if (type == null) {
            return new Problem(record.line(), sheetName, sourceRow, "MISSING_TYPE");
        }
        Integer number = integer(record.get("circuit_number"));
        if (number == null || number < 1) {
            return new Problem(record.line(), sheetName, sourceRow, "INVALID_NUMBER");
        }
        String name = text(record.get("name_ar"));
        if (name == null) {
            return new Problem(record.line(), sheetName, sourceRow, "MISSING_NAME");
        }
        String membersText = text(record.get("member_count"));
        Integer members = membersText == null ? null : integer(membersText);
        if (membersText != null && (members == null || members < 1 || members > 99)) {
            return new Problem(record.line(), sheetName, sourceRow, "INVALID_MEMBER_COUNT");
        }
        String seqText = text(record.get("seq"));
        Integer seq = seqText == null ? null : integer(seqText);
        if (seqText != null && seq == null) {
            return new Problem(record.line(), sheetName, sourceRow, "INVALID_SEQ");
        }
        String location = text(record.get("location"));
        String venue = text(record.get("venue_hall"));
        String days = text(record.get("sitting_days"));
        String formation = text(record.get("formation"));
        String notes = text(record.get("notes"));
        if (tooLong(type, 100) || tooLong(name, 300) || tooLong(location, 200) || tooLong(venue, 300)
                || tooLong(days, 300) || tooLong(formation, 50) || tooLong(notes, 2000)) {
            return new Problem(record.line(), sheetName, sourceRow, "TOO_LONG");
        }
        String governorate = location != null && CircuitSheets.GOVERNORATES.contains(location) ? location : null;
        String key = String.join("|", year, sheetName, type, number.toString(), location == null ? "" : location, name);
        String hash = hash(type, number.toString(), name, location, governorate, venue, days, formation,
                members == null ? null : members.toString(), notes);
        return new Candidate(record, sheet.get(), sourceRow, seq, type, number, name, location, governorate, venue, days,
                formation, members, notes, key, hash);
    }

    private static boolean tooLong(String value, int max) {
        return value != null && value.length() > max;
    }

    private static String text(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    private static Integer integer(String value) {
        String s = text(value);
        if (s == null) {
            return null;
        }
        try {
            // Excel exports whole numbers as "7" or "7.0".
            return s.matches("[0-9]+\\.0+") ? Integer.valueOf(s.substring(0, s.indexOf('.'))) : Integer.valueOf(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String searchText(Candidate r) {
        return ArabicText.normalize(String.join(" ", r.type(), String.valueOf(r.number()), r.name(),
                r.location() == null ? "" : r.location(), r.venue() == null ? "" : r.venue(),
                r.days() == null ? "" : r.days()));
    }

    static String hash(String... fields) {
        StringBuilder all = new StringBuilder();
        for (String field : fields) {
            all.append(field == null ? "\u0000" : field).append('\u001f');
        }
        return sha256(all.toString().getBytes(StandardCharsets.UTF_8));
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, Existing> existing(List<String> keys) {
        Map<String, Existing> found = new HashMap<>();
        if (keys.isEmpty()) {
            return found;
        }
        jdbc.query(con -> {
            var ps = con.prepareStatement("""
                    select id, court_id, natural_key, content_hash, source_row, source_seq, circuit_type, circuit_number,
                           name_ar, location_ar, governorate, venue_hall, sitting_days, bench_formation, member_count, notes
                    from court_circuit where natural_key = any (?)""");
            Array array = con.createArrayOf("varchar", keys.toArray());
            ps.setArray(1, array);
            return ps;
        }, rs -> {
            Integer members = rs.getObject("member_count", Integer.class);
            Integer seq = rs.getObject("source_seq", Integer.class);
            String current = hash(rs.getString("circuit_type"), String.valueOf(rs.getInt("circuit_number")),
                    rs.getString("name_ar"), rs.getString("location_ar"), rs.getString("governorate"),
                    rs.getString("venue_hall"), rs.getString("sitting_days"), rs.getString("bench_formation"),
                    members == null ? null : members.toString(), rs.getString("notes"));
            found.put(rs.getString("natural_key"), new Existing(rs.getObject("id", UUID.class),
                    rs.getObject("court_id", UUID.class), rs.getString("content_hash").strip(), current,
                    rs.getInt("source_row"), seq));
        });
        return found;
    }
}
