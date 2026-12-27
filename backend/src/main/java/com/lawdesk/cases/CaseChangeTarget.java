package com.lawdesk.cases;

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

/** LD-073: the basic data of a case (title, subject, opening date) is corrected through the approval cycle. The status, the reference and the assignment are protected. */
@Component
class CaseChangeTarget implements ChangeTarget {

    private final CaseService cases;
    private final JdbcClient jdbc;

    CaseChangeTarget(CaseService cases, JdbcClient jdbc) {
        this.cases = cases;
        this.jdbc = jdbc;
    }

    @Override
    public String type() {
        return "CASE";
    }

    @Override
    public Set<ChangeKind> kinds() {
        return Set.of(ChangeKind.EDIT);
    }

    @Override
    public Set<String> editableFields() {
        return Set.of("title", "subject", "openedOn");
    }

    @Override
    public boolean exists(UUID targetId, UUID caseId) {
        return targetId.equals(caseId) && jdbc.sql("select exists (select 1 from legal_case where id = :c)").param("c", caseId)
                .query(Boolean.class).single();
    }

    @Override
    public long versionOf(UUID targetId, UUID caseId) {
        return jdbc.sql("select version from legal_case where id = :c").param("c", caseId).query(Long.class).single();
    }

    @Override
    public boolean hidden(UUID targetId, UUID caseId) {
        return false;
    }

    @Override
    public Map<String, String> current(UUID targetId, UUID caseId, Set<String> fields) {
        Map<String, Object> row = jdbc.sql("select title, subject, opened_on from legal_case where id = :c").param("c", caseId)
                .query().singleRow();
        Map<String, String> out = new LinkedHashMap<>();
        for (String f : fields) {
            Object v = switch (f) {
                case "title" -> row.get("title");
                case "subject" -> row.get("subject");
                default -> row.get("opened_on");
            };
            out.put(f, v == null ? "" : v.toString());
        }
        return out;
    }

    @Override
    public void check(UUID targetId, UUID caseId, Map<String, String> proposed) {
        if (proposed.containsKey("title") && (proposed.get("title").isBlank() || proposed.get("title").length() > 200)) {
            throw new FieldErrorException("title", "Size");
        }
        if (proposed.containsKey("subject") && proposed.get("subject").length() > 4000) {
            throw new FieldErrorException("subject", "Size");
        }
        if (proposed.containsKey("openedOn")) {
            try {
                if (LocalDate.parse(proposed.get("openedOn")).isAfter(LocalDate.now())) {
                    throw new FieldErrorException("openedOn", "PastOrPresent");
                }
            } catch (DateTimeParseException e) {
                throw new FieldErrorException("openedOn", "Pattern");
            }
        }
    }

    @Override
    public void apply(ChangeKind kind, UUID targetId, UUID caseId, Map<String, String> proposed, String reason) {
        Map<String, Object> now = jdbc.sql("select title, case_type, subject, opened_on, version from legal_case where id = :c")
                .param("c", caseId).query().singleRow();
        String title = proposed.getOrDefault("title", (String) now.get("title"));
        String subject = proposed.containsKey("subject") ? proposed.get("subject") : (String) now.get("subject");
        LocalDate openedOn = proposed.containsKey("openedOn") ? LocalDate.parse(proposed.get("openedOn"))
                : ((java.sql.Date) now.get("opened_on")).toLocalDate();
        cases.update(caseId, new UpdateCaseRequest(title, (String) now.get("case_type"), subject, openedOn,
                ((Number) now.get("version")).longValue(), null, null, null, null));
    }

    @Override
    public List<Hidden> hiddenIn(UUID caseId) {
        return List.of();
    }
}
