package com.lawdesk.documents;

import java.sql.Timestamp;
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

/** LD-073: a recorded document is renamed, hidden or restored through the approval cycle; a new document is still added directly. */
@Component
class DocumentChangeTarget implements ChangeTarget {

    private final DocumentService documents;
    private final JdbcClient jdbc;

    DocumentChangeTarget(DocumentService documents, JdbcClient jdbc) {
        this.documents = documents;
        this.jdbc = jdbc;
    }

    @Override
    public String type() {
        return "DOCUMENT";
    }

    @Override
    public Set<ChangeKind> kinds() {
        return Set.of(ChangeKind.EDIT, ChangeKind.HIDE, ChangeKind.RESTORE);
    }

    @Override
    public Set<String> editableFields() {
        return Set.of("title", "description");
    }

    @Override
    public boolean exists(UUID targetId, UUID caseId) {
        return jdbc.sql("select exists (select 1 from case_document where id = :d and case_id = :c)").param("d", targetId)
                .param("c", caseId).query(Boolean.class).single();
    }

    @Override
    public long versionOf(UUID targetId, UUID caseId) {
        return jdbc.sql("select version from case_document where id = :d").param("d", targetId).query(Long.class).single();
    }

    @Override
    public boolean hidden(UUID targetId, UUID caseId) {
        return jdbc.sql("select withdrawn_at is not null from case_document where id = :d").param("d", targetId)
                .query(Boolean.class).single();
    }

    @Override
    public Map<String, String> current(UUID targetId, UUID caseId, Set<String> fields) {
        Map<String, Object> row = jdbc.sql("select title, description from case_document where id = :d").param("d", targetId)
                .query().singleRow();
        Map<String, String> out = new LinkedHashMap<>();
        for (String f : fields) {
            Object v = row.get(f);
            out.put(f, v == null ? "" : v.toString());
        }
        return out;
    }

    @Override
    public void check(UUID targetId, UUID caseId, Map<String, String> proposed) {
        if (proposed.containsKey("title") && (proposed.get("title").isBlank() || proposed.get("title").length() > 200)) {
            throw new FieldErrorException("title", "Size");
        }
        if (proposed.containsKey("description") && proposed.get("description").length() > 2000) {
            throw new FieldErrorException("description", "Size");
        }
    }

    @Override
    public void apply(ChangeKind kind, UUID targetId, UUID caseId, Map<String, String> proposed, String reason) {
        long version = versionOf(targetId, caseId);
        switch (kind) {
            case HIDE -> documents.withdraw(targetId, version, reason);
            case RESTORE -> documents.restore(targetId, version, reason);
            default -> {
                CaseDocument now = documents.get(targetId);
                documents.classify(targetId, version, proposed.getOrDefault("title", now.title()), now.categoryId(),
                        now.documentDate(), now.proceedingId(),
                        proposed.containsKey("description") ? (proposed.get("description").isBlank() ? null : proposed.get("description"))
                                : now.description());
            }
        }
    }

    @Override
    public List<Hidden> hiddenIn(UUID caseId) {
        return jdbc.sql("select id, withdrawn_at from case_document where case_id = :c and withdrawn_at is not null order by withdrawn_at desc")
                .param("c", caseId).query((rs, n) -> new Hidden(rs.getObject("id", UUID.class), ((Timestamp) rs.getObject("withdrawn_at")).toInstant()))
                .list();
    }
}
