package com.lawdesk.proceedings;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The tables of LD-061. Writers hold the lock of the judged proceeding, taken by the service. */
@Repository
class PostJudgmentRepository {

    record Record(String proceduralStatus, String citraDecision, String judicialStatus, long version) {
    }

    record Draft(UUID id, UUID litigantId, LocalDate startOn, String startBasis, String note, String legalBasisStatus, long version,
            java.time.Instant updatedAt) {
    }

    private final JdbcClient jdbc;

    PostJudgmentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The administrator's correction of a frozen judgment names the judgment for the length of this transaction only. */
    void allowCorrection(UUID judgmentId) {
        jdbc.sql("select set_config('lawdesk.judgment_correction', :id, true)").param("id", judgmentId.toString())
                .query(String.class).single();
    }

    /** Every draft of the judgment that is still a draft, with the litigant it belongs to. */
    List<Draft> liveDraftsOf(UUID judgmentId) {
        return jdbc.sql("""
                        select id, litigant_id, start_on, start_basis, note, legal_basis_status, version, updated_at
                        from judgment_party_deadline where judgment_id = :judgment and status = 'DRAFT' order by created_at""")
                .param("judgment", judgmentId)
                .query((rs, n) -> new Draft(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, LocalDate.class),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getLong(7), rs.getObject(8, OffsetDateTime.class).toInstant()))
                .list();
    }

    Optional<UUID> proceedingOf(UUID judgmentId) {
        return jdbc.sql("select proceeding_id from judgment where id = :id").param("id", judgmentId).query(UUID.class).optional();
    }

    boolean exists(UUID judgmentId) {
        return jdbc.sql("select exists (select 1 from judgment_procedural where judgment_id = :id)").param("id", judgmentId)
                .query(Boolean.class).single();
    }

    Optional<Record> find(UUID judgmentId) {
        return jdbc.sql("select procedural_status, citra_decision, judicial_status, version from judgment_procedural where judgment_id = :id")
                .param("id", judgmentId)
                .query((rs, n) -> new Record(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4))).optional();
    }

    void register(UUID judgmentId, UUID proceedingId, UUID caseId, String status, UUID actor) {
        jdbc.sql("""
                        insert into judgment_procedural (judgment_id, proceeding_id, case_id, procedural_status, created_by, updated_by)
                        values (:judgment, :proceeding, :case, :status, :actor, :actor)""")
                .param("judgment", judgmentId).param("proceeding", proceedingId).param("case", caseId).param("status", status)
                .param("actor", actor).update();
        jdbc.sql("insert into judgment_status_history (judgment_id, to_status, changed_by) values (:judgment, :status, :actor)")
                .param("judgment", judgmentId).param("status", status).param("actor", actor).update();
    }

    void addAuthority(UUID judgmentId, UUID caseId, String name, UUID actor) {
        jdbc.sql("""
                        insert into judgment_litigant (judgment_id, case_id, kind, label, created_by)
                        values (:judgment, :case, 'CITRA', :name, :actor)""")
                .param("judgment", judgmentId).param("case", caseId).param("name", name).param("actor", actor).update();
    }

    /** Adds the opposing parties of the case that are not litigants yet; {@code partyId} null means all of them. */
    int addOpponents(UUID judgmentId, UUID caseId, UUID partyId, String reason, UUID actor) {
        return jdbc.sql("""
                        insert into judgment_litigant (judgment_id, case_id, kind, case_party_id, party_role, label, added_reason, created_by)
                        select :judgment, cp.case_id, 'OPPOSING', cp.id, cp.role, p.name, :reason, :actor
                        from case_party cp join party p on p.id = cp.party_id
                        where cp.case_id = :case and cp.role = 'OPPONENT'
                          and (cast(:party as uuid) is null or cp.party_id = :party)
                          and not exists (select 1 from judgment_litigant l where l.judgment_id = :judgment and l.case_party_id = cp.id)""")
                .param("judgment", judgmentId).param("case", caseId).param("party", partyId).param("reason", reason)
                .param("actor", actor).update();
    }

    List<PostJudgmentRequests.CandidateView> candidates(UUID judgmentId, UUID caseId) {
        return jdbc.sql("""
                        select p.id, p.name from case_party cp join party p on p.id = cp.party_id
                        where cp.case_id = :case and cp.role = 'OPPONENT'
                          and not exists (select 1 from judgment_litigant l where l.judgment_id = :judgment and l.case_party_id = cp.id)
                        order by cp.created_at, p.name""")
                .param("judgment", judgmentId).param("case", caseId)
                .query((rs, n) -> new PostJudgmentRequests.CandidateView(rs.getObject(1, UUID.class), rs.getString(2))).list();
    }

    /** The authority first, then the opponents in the order recorded. */
    List<PostJudgmentRequests.LitigantView> litigants(UUID judgmentId) {
        return jdbc.sql("""
                        select l.id, l.kind, cp.party_id, l.label, l.position, l.added_reason,
                               d.id as draft_id, d.start_on, d.start_basis, d.note, d.legal_basis_status, d.version, d.updated_at
                        from judgment_litigant l
                        left join case_party cp on cp.id = l.case_party_id
                        left join judgment_party_deadline d on d.litigant_id = l.id and d.status = 'DRAFT'
                        where l.judgment_id = :judgment
                        order by (l.kind <> 'CITRA'), l.created_at, l.label, l.id""")
                .param("judgment", judgmentId).query((rs, n) -> litigant(rs)).list();
    }

    private static PostJudgmentRequests.LitigantView litigant(ResultSet rs) throws SQLException {
        UUID draftId = rs.getObject("draft_id", UUID.class);
        PostJudgmentRequests.DraftView draft = draftId == null ? null
                : new PostJudgmentRequests.DraftView(draftId, rs.getObject("start_on", LocalDate.class), rs.getString("start_basis"),
                        rs.getString("note"), rs.getString("legal_basis_status"), rs.getLong("version"),
                        rs.getObject("updated_at", OffsetDateTime.class).toInstant());
        return new PostJudgmentRequests.LitigantView(rs.getObject("id", UUID.class), rs.getString("kind"),
                rs.getObject("party_id", UUID.class), rs.getString("label"), rs.getString("position"), rs.getString("added_reason"), draft);
    }

    Optional<String> litigantName(UUID judgmentId, UUID litigantId) {
        return jdbc.sql("select label from judgment_litigant where id = :id and judgment_id = :judgment")
                .param("id", litigantId).param("judgment", judgmentId).query(String.class).optional();
    }

    Optional<Draft> liveDraft(UUID litigantId) {
        return jdbc.sql("""
                        select id, litigant_id, start_on, start_basis, note, legal_basis_status, version, updated_at
                        from judgment_party_deadline where litigant_id = :litigant and status = 'DRAFT'""")
                .param("litigant", litigantId)
                .query((rs, n) -> new Draft(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, LocalDate.class),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getLong(7), rs.getObject(8, OffsetDateTime.class).toInstant()))
                .optional();
    }

    void insertDraft(UUID judgmentId, UUID caseId, UUID litigantId, String appealType, LocalDate startOn, String basis, String note,
            UUID actor) {
        jdbc.sql("""
                        insert into judgment_party_deadline (judgment_id, case_id, litigant_id, appeal_type, start_on, start_basis, note,
                                                             created_by, updated_by)
                        values (:judgment, :case, :litigant, :type, :start, :basis, :note, :actor, :actor)""")
                .param("judgment", judgmentId).param("case", caseId).param("litigant", litigantId).param("type", appealType)
                .param("start", startOn).param("basis", basis).param("note", note).param("actor", actor).update();
    }

    int updateDraft(UUID id, long version, LocalDate startOn, String basis, String note, UUID actor) {
        return jdbc.sql("""
                        update judgment_party_deadline set start_on = :start, start_basis = :basis, note = :note, version = version + 1,
                               updated_at = now(), updated_by = :actor
                        where id = :id and version = :version and status = 'DRAFT'""")
                .param("id", id).param("version", version).param("start", startOn).param("basis", basis).param("note", note)
                .param("actor", actor).update();
    }

    int voidDraft(UUID id, long version, String reason, UUID actor) {
        return jdbc.sql("""
                        update judgment_party_deadline set status = 'VOID', void_reason = :reason, version = version + 1,
                               updated_at = now(), updated_by = :actor
                        where id = :id and version = :version and status = 'DRAFT'""")
                .param("id", id).param("version", version).param("reason", reason).param("actor", actor).update();
    }

    List<PostJudgmentRequests.HistoryView> history(UUID judgmentId) {
        return jdbc.sql("""
                        select from_status, to_status, changed_at, changed_by from judgment_status_history
                        where judgment_id = :id order by id""")
                .param("id", judgmentId)
                .query((rs, n) -> new PostJudgmentRequests.HistoryView(rs.getString(1), rs.getString(2),
                        rs.getObject(3, OffsetDateTime.class).toInstant(), rs.getObject(4, UUID.class)))
                .list();
    }

    String authorityName(UUID caseId) {
        return jdbc.sql("""
                        select p.name from case_party cp join party p on p.id = cp.party_id
                        where cp.case_id = :case and p.authority""")
                .param("case", caseId).query(String.class).optional()
                .orElseGet(() -> jdbc.sql("select name from party where authority").query(String.class).optional().orElse("الهيئة"));
    }
}
