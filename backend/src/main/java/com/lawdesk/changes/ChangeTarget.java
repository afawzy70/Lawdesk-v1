package com.lawdesk.changes;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * One kind of record that can be the subject of a change request (LD-073). The owner of the record implements it next to
 * its own service, so a request is carried out by the same code, with the same rules, as a direct change would be.
 */
public interface ChangeTarget {

    /** CASE, PROCEEDING, PARTY or DOCUMENT. */
    String type();

    Set<ChangeKind> kinds();

    /** The names of the fields an EDIT may name (the white list); the others are protected. */
    Set<String> editableFields();

    /** True when the record exists in that case. */
    boolean exists(UUID targetId, UUID caseId);

    /** The version of the record now (0 for a record without one). */
    long versionOf(UUID targetId, UUID caseId);

    /** True while the record is hidden (withdrawn, taken off the case). */
    boolean hidden(UUID targetId, UUID caseId);

    /** The values the fields have now, as text. */
    Map<String, String> current(UUID targetId, UUID caseId, Set<String> fields);

    /** A readable form of a stored value (for an id, its name); the value itself by default. */
    default String label(String field, String value) {
        return value;
    }

    /** Refuses a proposed value that could never be applied (wrong shape, a duplicate); changes nothing. */
    void check(UUID targetId, UUID caseId, Map<String, String> proposed);

    /** Carries the request out inside the caller's transaction, with the rules of the owner. */
    void apply(ChangeKind kind, UUID targetId, UUID caseId, Map<String, String> proposed, String reason);

    /** The hidden records of a case, newest first, without their content. */
    List<Hidden> hiddenIn(UUID caseId);

    record Hidden(UUID id, Instant at) {
    }
}
