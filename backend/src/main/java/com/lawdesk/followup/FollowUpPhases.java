package com.lawdesk.followup;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * How long each phase of the latest follow-up run took, and which phase is running now (LD-083). It holds phase names and
 * seconds only, never a record, so a rehearsal of a deployment can publish it; it is read while a run is still going, which
 * is exactly when a run that does not answer needs explaining.
 */
@Component
public class FollowUpPhases {

    /** One phase: its name, its length so far, and whether it is still running. */
    public record Phase(String name, double seconds, boolean running) {
    }

    /**
     * What the database says about the session of a run that is still going: the kind of event it waits on ("Lock" while it
     * waits for a lock another session holds), its state and how many sessions block it. No query text, no data.
     */
    public record Database(String waitEventType, String waitEvent, String state, int blockedBySessions) {
    }

    /**
     * The latest run: when it started, when it ended (null while running), its phases in order, how many other runs were
     * refused because this one was going, and, while it runs, what its database session waits for.
     */
    public record Snapshot(Instant startedAt, Instant finishedAt, List<Phase> phases, int runsRefusedWhileRunning,
            Database database) {
    }

    private final JdbcClient jdbc;
    private Integer backendPid;
    private int refused;

    FollowUpPhases(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private Instant startedAt;
    private Instant finishedAt;
    private final List<Phase> done = new ArrayList<>();
    private String current;
    private long currentStartedNanos;

    synchronized void begin(int pid) {
        backendPid = pid;
        refused = 0;
        startedAt = Instant.now();
        finishedAt = null;
        done.clear();
        current = null;
    }

    /** Another run was refused because one is going. */
    synchronized void refused() {
        refused++;
    }

    synchronized void end() {
        finishedAt = Instant.now();
        current = null;
    }

    /** Runs {@code work} as the phase {@code name}, timing it; a phase that throws stays listed as running. */
    <T> T phase(String name, Supplier<T> work) {
        start(name);
        T result = work.get();
        finish(name);
        return result;
    }

    private synchronized void start(String name) {
        current = name;
        currentStartedNanos = System.nanoTime();
    }

    private synchronized void finish(String name) {
        done.add(new Phase(name, (System.nanoTime() - currentStartedNanos) / 1e9, false));
        current = null;
    }

    public Snapshot snapshot() {
        Snapshot own = own();
        Integer pid = own.finishedAt() == null && own.startedAt() != null ? pidOfRun() : null;
        return new Snapshot(own.startedAt(), own.finishedAt(), own.phases(), own.runsRefusedWhileRunning(),
                pid == null ? null : database(pid));
    }

    private synchronized Integer pidOfRun() {
        return backendPid;
    }

    private synchronized Snapshot own() {
        List<Phase> phases = new ArrayList<>(done);
        if (current != null) {
            phases.add(new Phase(current, (System.nanoTime() - currentStartedNanos) / 1e9, true));
        }
        return new Snapshot(startedAt, finishedAt, phases, refused, null);
    }

    private Database database(int pid) {
        return jdbc.sql("""
                        select wait_event_type, wait_event, state, cardinality(pg_blocking_pids(pid)) as blockers
                        from pg_stat_activity where pid = :pid""").param("pid", pid)
                .query((rs, n) -> new Database(rs.getString("wait_event_type"), rs.getString("wait_event"),
                        rs.getString("state"), rs.getInt("blockers")))
                .optional().orElse(null);
    }
}
