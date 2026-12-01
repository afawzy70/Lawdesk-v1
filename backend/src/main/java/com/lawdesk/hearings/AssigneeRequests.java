package com.lawdesk.hearings;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.lawdesk.cases.CaseAccessPolicy;

/**
 * LD-069: the stored requests of an assistant to name another responsible member for a hearing. A hearing has at most
 * one open request; a request is closed once and kept.
 */
@Component
class AssigneeRequests {

    record Open(UUID id, UUID hearingId, UUID caseId, UUID memberId, UUID requestedBy) {
    }

    record Pending(UUID id, UUID hearingId, UUID caseId, String caseReferenceNo, LocalDate hearingDate,
            String currentMemberName, String requestedMemberName, String requestedByName, Instant requestedAt,
            boolean ownRequest) {
    }

    private static final String OPEN = "select id, hearing_id, case_id, member_id, requested_by"
            + " from hearing_assignee_request where decision is null";

    private final JdbcClient jdbc;

    AssigneeRequests(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Open openFor(UUID hearingId) {
        return jdbc.sql(OPEN + " and hearing_id = :hearing").param("hearing", hearingId).query(AssigneeRequests::open)
                .optional().orElse(null);
    }

    Open find(UUID id) {
        return jdbc.sql(OPEN + " and id = :id").param("id", id).query(AssigneeRequests::open).optional().orElse(null);
    }

    /** Every open request by hearing; they are few, so a page of hearings reads them once. */
    Map<UUID, Open> allOpen() {
        return jdbc.sql(OPEN).query(AssigneeRequests::open).list().stream()
                .collect(Collectors.toMap(Open::hearingId, Function.identity()));
    }

    UUID add(UUID hearingId, UUID caseId, UUID memberId, UUID actor) {
        return jdbc.sql("insert into hearing_assignee_request (hearing_id, case_id, member_id, requested_by)"
                        + " values (:hearing, :case, :member, :actor) returning id")
                .param("hearing", hearingId).param("case", caseId).param("member", memberId).param("actor", actor)
                .query(UUID.class).single();
    }

    /** Closes the open request of the hearing, if it has one. */
    void lapse(UUID hearingId, UUID actor) {
        jdbc.sql("update hearing_assignee_request set decision = 'LAPSED', decided_at = now(), decided_by = :actor"
                        + " where hearing_id = :hearing and decision is null")
                .param("hearing", hearingId).param("actor", actor).update();
    }

    boolean decide(UUID id, boolean approved, String note, UUID actor) {
        return jdbc.sql("update hearing_assignee_request set decision = :decision, decided_at = now(), decided_by = :actor,"
                        + " note = :note where id = :id and decision is null")
                .param("decision", approved ? "APPROVED" : "REJECTED").param("actor", actor).param("note", note)
                .param("id", id).update() == 1;
    }

    /** The open requests of the cases in {@code cases}, oldest first; one case when {@code caseId} is given. */
    List<Pending> pending(CaseAccessPolicy.Predicate cases, UUID caseId, UUID me) {
        var query = jdbc.sql("""
                        select r.id, r.hearing_id, r.case_id, c.reference_no, h.hearing_date, cur.display_name as current_name,
                               next.display_name as next_name, by.display_name as by_name, r.requested_at, r.requested_by
                        from hearing_assignee_request r
                        join hearing h on h.id = r.hearing_id
                        join legal_case c on c.id = r.case_id
                        join app_user next on next.id = r.member_id
                        left join app_user cur on cur.id = h.responsible_member_id
                        left join app_user by on by.id = r.requested_by
                        where r.decision is null and h.status = 'SCHEDULED' and c.status <> 'ARCHIVED'
                          and """ + " " + cases.sql() + (caseId == null ? "" : " and r.case_id = :one")
                        + " order by r.requested_at, r.id")
                .params(cases.params());
        if (caseId != null) {
            query = query.param("one", caseId);
        }
        return query.query((rs, n) -> new Pending(rs.getObject("id", UUID.class), rs.getObject("hearing_id", UUID.class),
                rs.getObject("case_id", UUID.class), rs.getString("reference_no"),
                rs.getObject("hearing_date", LocalDate.class), rs.getString("current_name"), rs.getString("next_name"),
                rs.getString("by_name"), rs.getTimestamp("requested_at").toInstant(),
                me.equals(rs.getObject("requested_by", UUID.class)))).list();
    }

    private static Open open(ResultSet rs, int n) throws SQLException {
        return new Open(rs.getObject("id", UUID.class), rs.getObject("hearing_id", UUID.class),
                rs.getObject("case_id", UUID.class), rs.getObject("member_id", UUID.class),
                rs.getObject("requested_by", UUID.class));
    }
}
