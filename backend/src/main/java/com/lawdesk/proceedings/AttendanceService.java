package com.lawdesk.proceedings;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.api.FieldErrorException;
import com.lawdesk.api.NotFoundException;
import com.lawdesk.audit.AuditLog;
import com.lawdesk.security.ActorRef;
import com.lawdesk.security.CurrentActor;

/**
 * LD-070: each recording adds a row, so what was recorded before stays; the latest row of a litigant is the current one.
 * Nothing here starts, ends or computes a period of appeal.
 */
@Service
class AttendanceService {

    private final JdbcClient jdbc;
    private final JudgmentRepository judgments;
    private final JudicialRecords records;
    private final CurrentActor currentActor;
    private final AuditLog audit;

    AttendanceService(JdbcClient jdbc, JudgmentRepository judgments, JudicialRecords records, CurrentActor currentActor,
            AuditLog audit) {
        this.jdbc = jdbc;
        this.judgments = judgments;
        this.records = records;
        this.currentActor = currentActor;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    List<AttendanceRequests.View> list(UUID judgmentId) {
        Judgment judgment = judgment(judgmentId);
        return views(judgmentId, records.proceeding(judgment.getProceedingId()).getCaseId());
    }

    @Transactional
    List<AttendanceRequests.View> record(UUID judgmentId, AttendanceRequests.Entries body) {
        ActorRef actor = currentActor.require();
        Judgment judgment = judgment(judgmentId);
        UUID caseId = records.lockedProceeding(judgment.getProceedingId()).getCaseId();
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < body.entries().size(); i++) {
            AttendanceRequests.Entry entry = body.entries().get(i);
            String field = "entries[" + i + "].";
            if (!seen.add(entry.casePartyId())) {
                throw new FieldErrorException(field + "casePartyId", "Unique");
            }
            check(entry, judgment.getJudgmentDate(), caseId, field);
            jdbc.sql("""
                    insert into judgment_attendance (judgment_id, case_id, case_party_id, party_name, attendance, served_on,
                                                     start_event, start_event_note, proof_document_id, recorded_by)
                    values (:judgment, :case, :party,
                            (select p.name from case_party cp join party p on p.id = cp.party_id where cp.id = :party),
                            :attendance, :served, :event, :note, :proof, :actor)""")
                    .param("judgment", judgmentId).param("case", caseId).param("party", entry.casePartyId())
                    .param("attendance", entry.attendance() == null ? null : entry.attendance().name())
                    .param("served", entry.servedOn())
                    .param("event", entry.startEvent() == null ? null : entry.startEvent().name())
                    .param("note", entry.startEventNote()).param("proof", entry.proofDocumentId())
                    .param("actor", actor.id()).update();
        }
        records.recordEvent(caseId, "JUDGMENT_ATTENDANCE_RECORDED", "Attendance and service of %d litigant(s) recorded for the judgment of %s"
                .formatted(body.entries().size(), judgment.getJudgmentDate()));
        audit.recordWithChange("JUDGMENT_ATTENDANCE_RECORD", actor.id(), actor.username(), "JUDGMENT", judgmentId.toString(),
                "litigants=" + body.entries().size());
        return views(judgmentId, caseId);
    }

    private void check(AttendanceRequests.Entry entry, LocalDate judgmentDate, UUID caseId, String field) {
        if (entry.empty()) {
            throw new FieldErrorException(field + "attendance", "NotNull");
        }
        if (entry.casePartyId() != null && !exists("select exists (select 1 from case_party where id = :id and case_id = :c)",
                entry.casePartyId(), caseId)) {
            throw new FieldErrorException(field + "casePartyId", "NotInCase");
        }
        // The authority is recorded without a party only when no party of the case stands for it.
        if (entry.casePartyId() == null && jdbc.sql(
                "select exists (select 1 from case_party where case_id = :c and role = 'CLIENT')")
                .param("c", caseId).query(Boolean.class).single()) {
            throw new FieldErrorException(field + "casePartyId", "NotNull");
        }
        if (entry.servedOn() != null && entry.servedOn().isBefore(judgmentDate)) {
            throw new FieldErrorException(field + "servedOn", "BeforeJudgment");
        }
        if (entry.startEvent() == AttendanceRequests.StartEvent.OTHER && entry.startEventNote() == null) {
            throw new FieldErrorException(field + "startEventNote", "NotBlank");
        }
        if (entry.proofDocumentId() != null && !exists(
                "select exists (select 1 from case_document where id = :id and case_id = :c and withdrawn_at is null)",
                entry.proofDocumentId(), caseId)) {
            throw new FieldErrorException(field + "proofDocumentId", "NotInCase");
        }
    }

    private boolean exists(String sql, UUID id, UUID caseId) {
        return jdbc.sql(sql).param("id", id).param("c", caseId).query(Boolean.class).single();
    }

    /** The parties of the case (and the authority when none stands for it), then those recorded that have since left. */
    private List<AttendanceRequests.View> views(UUID judgmentId, UUID caseId) {
        String latest = """
                (select distinct on (case_party_id) * from judgment_attendance
                 where judgment_id = :judgment order by case_party_id, seq desc)""";
        String columns = " a.attendance, a.served_on, a.start_event, a.start_event_note, a.proof_document_id, d.file_name,"
                + " a.recorded_at, u.display_name";
        String joins = " left join case_document d on d.id = a.proof_document_id left join app_user u on u.id = a.recorded_by";
        List<AttendanceRequests.View> views = new ArrayList<>(query("select cp.id as party, p.name, cp.role, false as former,"
                + columns + " from case_party cp join party p on p.id = cp.party_id left join " + latest
                + " a on a.case_party_id = cp.id" + joins + " where cp.case_id = :case order by cp.role, p.name, cp.id",
                judgmentId, caseId));
        if (views.stream().noneMatch(view -> "CLIENT".equals(view.role()))) {
            views.addAll(0, query("select null::uuid as party, null::varchar as name, null::varchar as role, false as former,"
                    + columns + " from (select 1) one left join (select * from " + latest + " l where l.case_party_id is null) a"
                    + " on true" + joins + " where :case::uuid is not null", judgmentId, caseId));
        }
        views.addAll(query("select a.case_party_id as party, a.party_name as name, null::varchar as role, true as former,"
                + columns + " from " + latest + " a" + joins + " where a.case_id = :case and a.case_party_id is not null"
                + " and not exists (select 1 from case_party cp where cp.id = a.case_party_id) order by a.party_name",
                judgmentId, caseId));
        return views;
    }

    private List<AttendanceRequests.View> query(String sql, UUID judgmentId, UUID caseId) {
        return jdbc.sql(sql).param("judgment", judgmentId).param("case", caseId).query((rs, n) -> {
            String attendance = rs.getString("attendance");
            String event = rs.getString("start_event");
            var at = rs.getTimestamp("recorded_at");
            return new AttendanceRequests.View(rs.getObject("party", UUID.class), rs.getString("name"), rs.getString("role"),
                    rs.getBoolean("former"), attendance == null ? null : AttendanceRequests.Attendance.valueOf(attendance),
                    rs.getObject("served_on", LocalDate.class),
                    event == null ? null : AttendanceRequests.StartEvent.valueOf(event), rs.getString("start_event_note"),
                    rs.getObject("proof_document_id", UUID.class), rs.getString("file_name"),
                    at == null ? null : at.toInstant(), rs.getString("display_name"));
        }).list();
    }

    private Judgment judgment(UUID id) {
        return judgments.findById(id).orElseThrow(() -> new NotFoundException("judgment"));
    }
}
