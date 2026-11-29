package com.lawdesk.courts;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.api.BusinessRuleException;
import com.lawdesk.api.NotFoundException;

/** The circuit chosen for a proceeding (optional, one per proceeding). Proceedings call this; they never read circuit tables. */
@Service
public class CircuitLinks {

    public static final String CIRCUIT_COURT_MISMATCH = "CIRCUIT_COURT_MISMATCH";
    public static final String CIRCUIT_INACTIVE = "CIRCUIT_INACTIVE";

    public record CircuitSummary(UUID id, UUID courtId, String circuitType, int circuitNumber, String nameAr,
            String locationAr, String governorate, String venueHall, String sittingDays, String benchFormation,
            Integer memberCount, boolean active) {
    }

    private final JdbcTemplate jdbc;

    CircuitLinks(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static CircuitSummary summary(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new CircuitSummary(rs.getObject("id", UUID.class), rs.getObject("court_id", UUID.class),
                rs.getString("circuit_type"), rs.getInt("circuit_number"), rs.getString("name_ar"),
                rs.getString("location_ar"), rs.getString("governorate"), rs.getString("venue_hall"),
                rs.getString("sitting_days"), rs.getString("bench_formation"),
                rs.getObject("member_count", Integer.class), rs.getBoolean("active"));
    }

    @Transactional(readOnly = true)
    public Optional<CircuitSummary> find(UUID proceedingId) {
        return jdbc.query("""
                select c.* from proceeding_circuit p join court_circuit c on c.id = p.circuit_id
                where p.proceeding_id = ?""", CircuitLinks::summary, proceedingId).stream().findFirst();
    }

    @Transactional(readOnly = true)
    public Map<UUID, CircuitSummary> findAll(Collection<UUID> proceedingIds) {
        Map<UUID, CircuitSummary> found = new HashMap<>();
        if (proceedingIds.isEmpty()) {
            return found;
        }
        jdbc.query(con -> {
            var ps = con.prepareStatement("""
                    select p.proceeding_id, c.* from proceeding_circuit p join court_circuit c on c.id = p.circuit_id
                    where p.proceeding_id = any (?)""");
            ps.setArray(1, con.createArrayOf("uuid", List.copyOf(proceedingIds).toArray()));
            return ps;
        }, rs -> {
            found.put(rs.getObject("proceeding_id", UUID.class), summary(rs, 0));
        });
        return found;
    }

    /** The circuit to choose for a court: it must exist, belong to that court and be active. */
    @Transactional(readOnly = true)
    public CircuitSummary requireUsable(UUID circuitId, UUID courtId) {
        CircuitSummary circuit = jdbc.query("select * from court_circuit where id = ?", CircuitLinks::summary, circuitId)
                .stream().findFirst().orElseThrow(() -> new NotFoundException("circuit"));
        if (!circuit.courtId().equals(courtId)) {
            throw new BusinessRuleException(CIRCUIT_COURT_MISMATCH, "the circuit belongs to another court");
        }
        if (!circuit.active()) {
            throw new BusinessRuleException(CIRCUIT_INACTIVE, "the circuit is deactivated");
        }
        return circuit;
    }

    @Transactional
    public void set(UUID proceedingId, UUID circuitId, UUID actorId) {
        jdbc.update("""
                insert into proceeding_circuit (proceeding_id, circuit_id, created_by) values (?, ?, ?)
                on conflict (proceeding_id) do update set circuit_id = excluded.circuit_id""", proceedingId, circuitId,
                actorId);
    }

    @Transactional
    public void clear(UUID proceedingId) {
        jdbc.update("delete from proceeding_circuit where proceeding_id = ?", proceedingId);
    }
}
