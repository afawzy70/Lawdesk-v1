package com.lawdesk.cases;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.lawdesk.changes.ChangeKind;
import com.lawdesk.changes.ChangeTarget;

/** LD-073: taking a party off a case and putting it back go through the approval cycle; nothing is deleted. */
@Component
class PartyChangeTarget implements ChangeTarget {

    private final PartyService parties;
    private final JdbcClient jdbc;

    PartyChangeTarget(PartyService parties, JdbcClient jdbc) {
        this.parties = parties;
        this.jdbc = jdbc;
    }

    @Override
    public String type() {
        return "PARTY";
    }

    @Override
    public Set<ChangeKind> kinds() {
        return Set.of(ChangeKind.HIDE, ChangeKind.RESTORE);
    }

    @Override
    public Set<String> editableFields() {
        return Set.of();
    }

    @Override
    public boolean exists(UUID targetId, UUID caseId) {
        return jdbc.sql("""
                select exists (select 1 from case_party where case_id = :c and party_id = :p)
                    or exists (select 1 from case_party_departed where case_id = :c and party_id = :p)""")
                .param("c", caseId).param("p", targetId).query(Boolean.class).single();
    }

    @Override
    public long versionOf(UUID targetId, UUID caseId) {
        return 0;
    }

    @Override
    public boolean hidden(UUID targetId, UUID caseId) {
        return !jdbc.sql("select exists (select 1 from case_party where case_id = :c and party_id = :p)")
                .param("c", caseId).param("p", targetId).query(Boolean.class).single();
    }

    @Override
    public Map<String, String> current(UUID targetId, UUID caseId, Set<String> fields) {
        return Map.of();
    }

    @Override
    public void check(UUID targetId, UUID caseId, Map<String, String> proposed) {
        // no field of a party is edited by a request
    }

    @Override
    public void apply(ChangeKind kind, UUID targetId, UUID caseId, Map<String, String> proposed, String reason) {
        if (kind == ChangeKind.HIDE) {
            parties.unlink(caseId, targetId, reason);
        } else {
            parties.restore(caseId, targetId, reason);
        }
    }

    @Override
    public List<Hidden> hiddenIn(UUID caseId) {
        return jdbc.sql("""
                select d.party_id, max(d.left_at) as at from case_party_departed d
                where d.case_id = :c and not exists (select 1 from case_party p where p.case_id = d.case_id and p.party_id = d.party_id)
                group by d.party_id order by 2 desc""").param("c", caseId)
                .query((rs, n) -> new Hidden(rs.getObject("party_id", UUID.class), ((Timestamp) rs.getObject("at")).toInstant())).list();
    }
}
