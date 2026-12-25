package com.lawdesk.changes;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** SQL of the change requests and their events (V976__LD-073_change_requests.sql). */
@Repository
class ChangeRequestStore {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static final String SELECT = """
            select r.id, r.number, r.kind, r.target_type, r.target_id, r.case_id, c.reference_no, cast(r.changes as text) as changes,
                   r.reason, r.supporting_document_id, r.status, r.requested_by, u.display_name, r.requested_at, r.decided_by,
                   r.decided_at, r.decision_reason, r.applied_at, r.last_apply_error, r.target_version
            from change_request r join legal_case c on c.id = r.case_id join app_user u on u.id = r.requested_by""";

    /** A row as stored; {@code changes} are the stored current/proposed pairs. */
    record Row(UUID id, long number, ChangeKind kind, String targetType, UUID targetId, UUID caseId, String caseReferenceNo,
            List<ChangeRequests.Change> changes, String reason, UUID supportingDocumentId, String status, UUID requestedBy,
            String requestedByName, java.time.Instant requestedAt, UUID decidedBy, java.time.Instant decidedAt,
            String decisionReason, java.time.Instant appliedAt, String lastApplyError, long targetVersion) {
    }

    private final JdbcClient jdbc;

    ChangeRequestStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Row row(ResultSet rs, int n) throws SQLException {
        List<ChangeRequests.Change> changes = null;
        String json = rs.getString("changes");
        if (json != null) {
            changes = MAPPER.readValue(json, new TypeReference<List<ChangeRequests.Change>>() {
            });
        }
        return new Row(rs.getObject("id", UUID.class), rs.getLong("number"), ChangeKind.valueOf(rs.getString("kind")),
                rs.getString("target_type"), rs.getObject("target_id", UUID.class), rs.getObject("case_id", UUID.class),
                rs.getString("reference_no"), changes, rs.getString("reason"), rs.getObject("supporting_document_id", UUID.class),
                rs.getString("status"), rs.getObject("requested_by", UUID.class), rs.getString("display_name"),
                rs.getTimestamp("requested_at").toInstant(), rs.getObject("decided_by", UUID.class),
                rs.getTimestamp("decided_at") == null ? null : rs.getTimestamp("decided_at").toInstant(),
                rs.getString("decision_reason"), rs.getTimestamp("applied_at") == null ? null : rs.getTimestamp("applied_at").toInstant(),
                rs.getString("last_apply_error"), rs.getLong("target_version"));
    }

    Optional<Row> find(UUID id) {
        return jdbc.sql(SELECT + " where r.id = :id").param("id", id).query(ChangeRequestStore::row).optional();
    }

    Optional<Row> lock(UUID id) {
        return jdbc.sql(SELECT + " where r.id = :id for update of r").param("id", id).query(ChangeRequestStore::row).optional();
    }

    List<Row> list(String status, UUID requester, UUID caseId, int limit, int offset) {
        return jdbc.sql(SELECT + """
                
                 where (cast(:status as text) is null or r.status = :status)
                   and (cast(:requester as uuid) is null or r.requested_by = :requester)
                   and (cast(:caseId as uuid) is null or r.case_id = :caseId)
                 order by r.requested_at desc, r.number desc limit :limit offset :offset""")
                .param("status", status).param("requester", requester).param("caseId", caseId)
                .param("limit", limit).param("offset", offset).query(ChangeRequestStore::row).list();
    }

    long count(String status, UUID requester, UUID caseId) {
        return jdbc.sql("""
                select count(*) from change_request r
                where (cast(:status as text) is null or r.status = :status)
                  and (cast(:requester as uuid) is null or r.requested_by = :requester)
                  and (cast(:caseId as uuid) is null or r.case_id = :caseId)""")
                .param("status", status).param("requester", requester).param("caseId", caseId).query(Long.class).single();
    }

    UUID insert(ChangeRequests.Submit s, long version, List<ChangeRequests.Change> changes, UUID actor) {
        return jdbc.sql("""
                insert into change_request (kind, target_type, target_id, case_id, target_version, changes, reason,
                                            supporting_document_id, requested_by)
                values (:kind, :type, :target, :case, :version, cast(:changes as jsonb), :reason, :doc, :actor)
                returning id""")
                .param("kind", s.kind().name()).param("type", s.targetType()).param("target", s.targetId()).param("case", s.caseId())
                .param("version", version).param("changes", changes == null ? null : MAPPER.writeValueAsString(changes))
                .param("reason", s.reason().strip()).param("doc", s.supportingDocumentId()).param("actor", actor)
                .query(UUID.class).single();
    }

    int decide(UUID id, String status, UUID actor, String reason) {
        return jdbc.sql("""
                update change_request set status = :status, decided_by = :actor, decided_at = now(), decision_reason = :reason,
                       last_apply_error = null
                where id = :id and status = 'PENDING'""")
                .param("status", status).param("actor", actor).param("reason", reason).param("id", id).update();
    }

    void applied(UUID id) {
        jdbc.sql("update change_request set applied_at = now() where id = :id and applied_at is null").param("id", id).update();
    }

    void failed(UUID id, String error) {
        jdbc.sql("update change_request set last_apply_error = :error where id = :id and status = 'PENDING'")
                .param("error", error.length() > 500 ? error.substring(0, 500) : error).param("id", id).update();
    }

    void event(UUID requestId, String event, UUID actor, String note) {
        jdbc.sql("insert into change_request_event (request_id, event, actor_id, note) values (:r, :e, :a, :n)")
                .param("r", requestId).param("e", event).param("a", actor)
                .param("n", note == null ? null : note.length() > 500 ? note.substring(0, 500) : note).update();
    }

    List<ChangeRequests.Event> events(int limit, int offset) {
        return jdbc.sql("""
                select e.id, e.request_id, r.number, e.event, e.actor_id, e.at, e.note
                from change_request_event e join change_request r on r.id = e.request_id
                order by e.id desc limit :limit offset :offset""").param("limit", limit).param("offset", offset)
                .query((rs, n) -> new ChangeRequests.Event(rs.getLong("id"), rs.getObject("request_id", UUID.class), rs.getLong("number"),
                        rs.getString("event"), rs.getObject("actor_id", UUID.class), rs.getTimestamp("at").toInstant(), rs.getString("note")))
                .list();
    }

    long eventCount() {
        return jdbc.sql("select count(*) from change_request_event").query(Long.class).single();
    }

    /** May this user submit for the case: its responsible researcher, that researcher's direct supervisor, or the head of the section when there is none. */
    boolean mayRequest(UUID user, UUID caseId) {
        return jdbc.sql("""
                select exists (
                  select 1 from legal_case c join app_user p on p.id = c.primary_member_id
                  where c.id = :case and (
                        p.id = :user or c.alternate_member_id = :user
                     or p.direct_supervisor_id = :user
                     or (p.direct_supervisor_id is null and p.org_unit_id is not null and exists (
                           select 1 from app_user h join user_role ur on ur.user_id = h.id join app_role r on r.id = ur.role_id
                           where h.id = :user and h.enabled and r.code = 'SECTION_HEAD' and h.org_unit_id = p.org_unit_id))))""")
                .param("case", caseId).param("user", user).query(Boolean.class).single();
    }

    List<UUID> administrators() {
        return jdbc.sql("""
                select u.id from app_user u
                where u.enabled and exists (select 1 from user_role ur join role_permission rp on rp.role_id = ur.role_id
                                            where ur.user_id = u.id and rp.permission = 'ROLE_MANAGE')
                order by u.id""").query(UUID.class).list();
    }

    Optional<UUID> openRequest(String targetType, UUID targetId, UUID caseId) {
        return jdbc.sql("select id from change_request where target_type = :t and target_id = :i and case_id = :c and status = 'PENDING'")
                .param("t", targetType).param("i", targetId).param("c", caseId).query(UUID.class).optional();
    }

    boolean documentOfCase(UUID documentId, UUID caseId) {
        return jdbc.sql("select exists (select 1 from case_document where id = :d and case_id = :c)")
                .param("d", documentId).param("c", caseId).query(Boolean.class).single();
    }

    String caseReference(UUID caseId) {
        return jdbc.sql("select reference_no from legal_case where id = :c").param("c", caseId).query(String.class).optional().orElse("");
    }
}
