package com.lawdesk.followup;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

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

    /** The latest run: when it started, when it ended (null while running) and its phases in order. */
    public record Snapshot(Instant startedAt, Instant finishedAt, List<Phase> phases) {
    }

    private Instant startedAt;
    private Instant finishedAt;
    private final List<Phase> done = new ArrayList<>();
    private String current;
    private long currentStartedNanos;

    synchronized void begin() {
        startedAt = Instant.now();
        finishedAt = null;
        done.clear();
        current = null;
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

    public synchronized Snapshot snapshot() {
        List<Phase> phases = new ArrayList<>(done);
        if (current != null) {
            phases.add(new Phase(current, (System.nanoTime() - currentStartedNanos) / 1e9, true));
        }
        return new Snapshot(startedAt, finishedAt, phases);
    }
}
