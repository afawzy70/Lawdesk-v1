package com.lawdesk.proceedings;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The tables of LD-062. Writers hold the lock of the judged proceeding, taken by the service. */
@Repository
class AppealRepository {

    record Litigant(String kind, String label) {
    }

    record Filing(UUID id, UUID litigantId, UUID proceedingId, String status, long version) {
    }

    private final JdbcClient jdbc;

    AppealRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Litigant> litigant(UUID judgmentId, UUID litigantId) {
        return jdbc.sql("select kind, label from judgment_litigant where id = :id and judgment_id = :judgment")
                .param("id", litigantId).param("judgment", judgmentId)
                .query((rs, n) -> new Litigant(rs.getString(1), rs.getString(2))).optional();
    }

    void addDecision(UUID judgmentId, String decision, String reason, String approver, LocalDate decidedOn, UUID actor) {
        jdbc.sql("""
                        insert into judgment_appeal_decision (judgment_id, decision, reason, approver_name, decided_on, recorded_by)
                        values (:judgment, :decision, :reason, :approver, :on, :actor)""")
                .param("judgment", judgmentId).param("decision", decision).param("reason", reason).param("approver", approver)
                .param("on", decidedOn).param("actor", actor).update();
    }

    Optional<String> latestDecision(UUID judgmentId) {
        return jdbc.sql("select decision from judgment_appeal_decision where judgment_id = :id order by id desc limit 1")
                .param("id", judgmentId).query(String.class).optional();
    }

    /** The kinds of the litigants with a live appeal. */
    List<String> filedKinds(UUID judgmentId) {
        return jdbc.sql("""
                        select l.kind from judgment_appeal a join judgment_litigant l on l.id = a.litigant_id
                        where a.judgment_id = :id and a.status = 'FILED'""")
                .param("id", judgmentId).query(String.class).list();
    }

    boolean hasLiveAppeal(UUID litigantId) {
        return jdbc.sql("select exists (select 1 from judgment_appeal where litigant_id = :id and status = 'FILED')")
                .param("id", litigantId).query(Boolean.class).single();
    }

    boolean proceedingTaken(UUID proceedingId) {
        return jdbc.sql("select exists (select 1 from judgment_appeal where proceeding_id = :id and status = 'FILED')")
                .param("id", proceedingId).query(Boolean.class).single();
    }

    UUID insert(UUID judgmentId, UUID caseId, UUID litigantId, UUID parentId, String type, UUID proceedingId, LocalDate filedOn,
            String capacity, String note, UUID actor) {
        return jdbc.sql("""
                        insert into judgment_appeal (judgment_id, case_id, litigant_id, parent_proceeding_id, appeal_type, proceeding_id,
                                                     filed_on, citra_capacity, note, created_by, updated_by)
                        values (:judgment, :case, :litigant, :parent, :type, :proceeding, :on, :capacity, :note, :actor, :actor)
                        returning id""")
                .param("judgment", judgmentId).param("case", caseId).param("litigant", litigantId).param("parent", parentId)
                .param("type", type).param("proceeding", proceedingId).param("on", filedOn).param("capacity", capacity)
                .param("note", note).param("actor", actor).query(UUID.class).single();
    }

    Optional<Filing> filing(UUID judgmentId, UUID appealId) {
        return jdbc.sql("""
                        select id, litigant_id, proceeding_id, status, version from judgment_appeal
                        where id = :id and judgment_id = :judgment""")
                .param("id", appealId).param("judgment", judgmentId)
                .query((rs, n) -> new Filing(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                        rs.getString(4), rs.getLong(5)))
                .optional();
    }

    int voidFiling(UUID id, long version, String reason, UUID actor) {
        return jdbc.sql("""
                        update judgment_appeal set status = 'VOID', void_reason = :reason, version = version + 1, updated_at = now(),
                               updated_by = :actor
                        where id = :id and version = :version and status = 'FILED'""")
                .param("id", id).param("version", version).param("reason", reason).param("actor", actor).update();
    }

    /** Writes the opposing positions, the authority's decision and the statuses that the recorded filings and decisions give. */
    void applyState(UUID judgmentId, String status, String citraDecision, String judicialStatus, UUID actor) {
        jdbc.sql("""
                        update judgment_litigant l set position = case when exists (select 1 from judgment_appeal a
                                   where a.litigant_id = l.id and a.status = 'FILED') then 'APPEALED' else 'UNRESOLVED' end
                        where l.judgment_id = :judgment and l.kind = 'OPPOSING'""")
                .param("judgment", judgmentId).update();
        jdbc.sql("""
                        update judgment_procedural set procedural_status = :status, citra_decision = :decision,
                               judicial_status = :judicial, version = version + 1, updated_at = now(), updated_by = :actor
                        where judgment_id = :judgment""")
                .param("judgment", judgmentId).param("status", status).param("decision", citraDecision)
                .param("judicial", judicialStatus).param("actor", actor).update();
    }

    void addHistory(UUID judgmentId, String from, String to, UUID actor) {
        jdbc.sql("insert into judgment_status_history (judgment_id, from_status, to_status, changed_by) values (:j, :from, :to, :actor)")
                .param("j", judgmentId).param("from", from).param("to", to).param("actor", actor).update();
    }

    /** The document's title when it belongs to the case and is not withdrawn. */
    Optional<String> documentTitle(UUID documentId, UUID caseId) {
        return jdbc.sql("select title from case_document where id = :id and case_id = :case and withdrawn_at is null")
                .param("id", documentId).param("case", caseId).query(String.class).optional();
    }

    int addDocument(UUID appealId, UUID documentId, UUID caseId, UUID actor) {
        return jdbc.sql("""
                        insert into judgment_appeal_document (appeal_id, document_id, case_id, added_by)
                        values (:appeal, :document, :case, :actor) on conflict (appeal_id, document_id) do nothing""")
                .param("appeal", appealId).param("document", documentId).param("case", caseId).param("actor", actor).update();
    }

    int removeDocument(UUID appealId, UUID documentId) {
        return jdbc.sql("delete from judgment_appeal_document where appeal_id = :appeal and document_id = :document")
                .param("appeal", appealId).param("document", documentId).update();
    }

    List<PostJudgmentRequests.DecisionView> decisions(UUID judgmentId) {
        return jdbc.sql("""
                        select decision, reason, approver_name, decided_on, recorded_at, recorded_by from judgment_appeal_decision
                        where judgment_id = :id order by id""")
                .param("id", judgmentId)
                .query((rs, n) -> new PostJudgmentRequests.DecisionView(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getObject(4, LocalDate.class), rs.getObject(5, OffsetDateTime.class).toInstant(), rs.getObject(6, UUID.class)))
                .list();
    }

    /** Document titles are included only for a reader who may see documents. */
    List<PostJudgmentRequests.AppealView> appeals(UUID judgmentId, boolean withDocuments) {
        return jdbc.sql("""
                        select a.id, a.litigant_id, a.appeal_type, a.proceeding_id, p.court_case_number, p.court_case_year,
                               c.name_ar, c.name_en, cc.name_ar as circuit_ar, a.filed_on, a.citra_capacity,
                               a.note, a.status, a.void_reason, a.version
                        from judgment_appeal a
                        join proceeding p on p.id = a.proceeding_id
                        join court c on c.id = p.court_id
                        left join proceeding_circuit pc on pc.proceeding_id = p.id
                        left join court_circuit cc on cc.id = pc.circuit_id
                        where a.judgment_id = :id order by a.created_at, a.id""")
                .param("id", judgmentId)
                .query((rs, n) -> {
                    UUID id = rs.getObject("id", UUID.class);
                    return new PostJudgmentRequests.AppealView(id, rs.getObject("litigant_id", UUID.class), rs.getString("appeal_type"),
                            rs.getObject("proceeding_id", UUID.class), rs.getString("court_case_number"), rs.getInt("court_case_year"),
                            rs.getString("name_ar"), rs.getString("name_en"), rs.getString("circuit_ar"),
                            rs.getObject("filed_on", LocalDate.class), rs.getString("citra_capacity"), rs.getString("note"),
                            rs.getString("status"), rs.getString("void_reason"), rs.getLong("version"),
                            withDocuments ? documents(id) : List.of());
                })
                .list();
    }

    private List<PostJudgmentRequests.DocumentView> documents(UUID appealId) {
        return jdbc.sql("""
                        select d.id, d.title from judgment_appeal_document x join case_document d on d.id = x.document_id
                        where x.appeal_id = :id and d.withdrawn_at is null order by x.added_at, d.id""")
                .param("id", appealId)
                .query((rs, n) -> new PostJudgmentRequests.DocumentView(rs.getObject(1, UUID.class), rs.getString(2))).list();
    }

    List<PostJudgmentRequests.LinkableView> linkable(UUID parentId, String stage) {
        return jdbc.sql("""
                        select id, court_case_number, court_case_year, filing_date from proceeding p
                        where p.parent_proceeding_id = :parent and p.stage = :stage
                          and not exists (select 1 from judgment_appeal a where a.proceeding_id = p.id and a.status = 'FILED')
                        order by p.filing_date, p.created_at""")
                .param("parent", parentId).param("stage", stage)
                .query((rs, n) -> new PostJudgmentRequests.LinkableView(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3),
                        rs.getObject(4, LocalDate.class)))
                .list();
    }
}
