package com.lawdesk.proceedings;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.lawdesk.api.FieldErrorException;
import com.lawdesk.changes.ChangeKind;
import com.lawdesk.changes.ChangeTarget;

/** LD-073: the court number, the year and the filing date of a stage are corrected through the approval cycle; the number is still recorded once per court, year and stage. */
@Component
class ProceedingChangeTarget implements ChangeTarget {

    private final ProceedingService proceedings;
    private final JdbcClient jdbc;

    ProceedingChangeTarget(ProceedingService proceedings, JdbcClient jdbc) {
        this.proceedings = proceedings;
        this.jdbc = jdbc;
    }

    @Override
    public String type() {
        return "PROCEEDING";
    }

    @Override
    public Set<ChangeKind> kinds() {
        return Set.of(ChangeKind.EDIT);
    }

    @Override
    public Set<String> editableFields() {
        return Set.of("courtId", "courtCaseNumber", "courtCaseYear", "filingDate");
    }

    @Override
    public boolean exists(UUID targetId, UUID caseId) {
        return jdbc.sql("select exists (select 1 from proceeding where id = :p and case_id = :c)").param("p", targetId)
                .param("c", caseId).query(Boolean.class).single();
    }

    @Override
    public long versionOf(UUID targetId, UUID caseId) {
        return jdbc.sql("select version from proceeding where id = :p").param("p", targetId).query(Long.class).single();
    }

    @Override
    public boolean hidden(UUID targetId, UUID caseId) {
        return false;
    }

    @Override
    public Map<String, String> current(UUID targetId, UUID caseId, Set<String> fields) {
        Map<String, Object> row = jdbc.sql("select court_id, court_case_number, court_case_year, filing_date from proceeding where id = :p")
                .param("p", targetId).query().singleRow();
        Map<String, String> out = new LinkedHashMap<>();
        for (String f : fields) {
            Object v = switch (f) {
                case "courtId" -> row.get("court_id");
                case "courtCaseNumber" -> row.get("court_case_number");
                case "courtCaseYear" -> row.get("court_case_year");
                default -> row.get("filing_date");
            };
            out.put(f, v == null ? "" : v.toString());
        }
        return out;
    }

    @Override
    public String label(String field, String value) {
        if (!field.equals("courtId") || value == null || value.isBlank()) {
            return value;
        }
        try {
            return jdbc.sql("select name_ar from court where id = :c").param("c", UUID.fromString(value)).query(String.class).optional().orElse(value);
        } catch (IllegalArgumentException e) {
            return value;
        }
    }

    @Override
    public void check(UUID targetId, UUID caseId, Map<String, String> proposed) {
        Map<String, Object> row = jdbc.sql("select court_id, court_case_number, court_case_year, stage from proceeding where id = :p")
                .param("p", targetId).query().singleRow();
        UUID court = (UUID) row.get("court_id");
        if (proposed.containsKey("courtId")) {
            try {
                court = UUID.fromString(proposed.get("courtId"));
            } catch (IllegalArgumentException e) {
                throw new FieldErrorException("courtId", "Pattern");
            }
            if (!jdbc.sql("select exists (select 1 from court where id = :c and level = :stage)").param("c", court)
                    .param("stage", row.get("stage")).query(Boolean.class).single()) {
                throw new FieldErrorException("courtId", "NotFound");
            }
        }
        String number = proposed.getOrDefault("courtCaseNumber", (String) row.get("court_case_number"));
        int year;
        try {
            year = proposed.containsKey("courtCaseYear") ? Integer.parseInt(proposed.get("courtCaseYear"))
                    : ((Number) row.get("court_case_year")).intValue();
        } catch (NumberFormatException e) {
            throw new FieldErrorException("courtCaseYear", "Pattern");
        }
        if (number.isBlank() || number.length() > 32) {
            throw new FieldErrorException("courtCaseNumber", "Size");
        }
        if (year < 1900 || year > 2100) {
            throw new FieldErrorException("courtCaseYear", "Range");
        }
        if (proposed.containsKey("filingDate")) {
            try {
                if (LocalDate.parse(proposed.get("filingDate")).isAfter(LocalDate.now())) {
                    throw new FieldErrorException("filingDate", "PastOrPresent");
                }
            } catch (DateTimeParseException e) {
                throw new FieldErrorException("filingDate", "Pattern");
            }
        }
        boolean taken = jdbc.sql("""
                select exists (select 1 from proceeding where id <> :p and court_id = :court and court_case_year = :year
                               and lower(court_case_number) = lower(:number) and stage = :stage)""")
                .param("p", targetId).param("court", court).param("year", year).param("number", number)
                .param("stage", row.get("stage")).query(Boolean.class).single();
        if (taken) {
            throw new com.lawdesk.api.BusinessRuleException("CHANGE_NUMBER_TAKEN", "this number is already recorded at this court for this stage");
        }
    }

    @Override
    public void apply(ChangeKind kind, UUID targetId, UUID caseId, Map<String, String> proposed, String reason) {
        Map<String, Object> now = jdbc.sql("""
                select court_id, court_case_number, court_case_year, filing_date, version from proceeding where id = :p""")
                .param("p", targetId).query().singleRow();
        proceedings.update(targetId, new ProceedingRequests.Update(
                proposed.containsKey("courtId") ? UUID.fromString(proposed.get("courtId")) : (UUID) now.get("court_id"),
                proposed.getOrDefault("courtCaseNumber", (String) now.get("court_case_number")),
                proposed.containsKey("courtCaseYear") ? Integer.valueOf(proposed.get("courtCaseYear"))
                        : ((Number) now.get("court_case_year")).intValue(),
                proposed.containsKey("filingDate") ? LocalDate.parse(proposed.get("filingDate"))
                        : ((java.sql.Date) now.get("filing_date")).toLocalDate(),
                ((Number) now.get("version")).longValue(), null, null, null));
    }

    @Override
    public List<Hidden> hiddenIn(UUID caseId) {
        return List.of();
    }
}
