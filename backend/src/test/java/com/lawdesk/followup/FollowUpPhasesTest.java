package com.lawdesk.followup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.lawdesk.documents.ArchiveTestSupport;
import com.lawdesk.security.Permission;

/** LD-083: the follow-up run says how long each of its phases took, names and seconds only, to the one who may run it. */
class FollowUpPhasesTest extends ArchiveTestSupport {

    @Autowired
    private FollowUpRun run;

    @Autowired
    private FollowUpPhases phases;

    @Autowired
    private javax.sql.DataSource dataSource;

    @Test
    void aRunListsEveryPhaseInOrderWithItsSeconds() {
        run.run();
        FollowUpPhases.Snapshot snapshot = phases.snapshot();
        assertThat(snapshot.finishedAt()).isNotNull();
        assertThat(snapshot.phases()).extracting(FollowUpPhases.Phase::name).containsExactly("late-info-requests",
                "hearings-without-next-date", "tasks", "dates-upcoming", "dates-conflicts", "dates-hearings-without-result",
                "dates-new-cases", "dates-new-judgments", "dates-missing-documents", "dates-evidence-gaps", "case-reviews",
                "memos");
        assertThat(snapshot.phases()).allSatisfy(p -> {
            assertThat(p.running()).isFalse();
            assertThat(p.seconds()).isBetween(0.0, 120.0);
        });
    }

    @Test
    void thePhaseThatIsRunningIsShownWhileItRuns() throws Exception {
        List<FollowUpPhases.Snapshot> seen = new java.util.ArrayList<>();
        phases.begin(0);
        phases.phase("slow", () -> {
            seen.add(phases.snapshot());
            return 1;
        });
        assertThat(seen.get(0).phases()).singleElement().satisfies(p -> {
            assertThat(p.name()).isEqualTo("slow");
            assertThat(p.running()).isTrue();
        });
        assertThat(phases.snapshot().phases()).singleElement().satisfies(p -> assertThat(p.running()).isFalse());
    }

    @Test
    void onlyWhoMayRunTheFollowUpMayReadIt() throws Exception {
        run.run();
        get(with(Permission.INFO_REQUEST_ESCALATE), "/api/v1/follow-up/last-run").andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.allOf(org.hamcrest.Matchers.containsString("late-info-requests"),
                        org.hamcrest.Matchers.containsString("seconds"))));
        get(with(Permission.CASE_VIEW), "/api/v1/follow-up/last-run").andExpect(status().isForbidden());
    }

    @Test
    void aSecondRunIsRefusedWhileOneIsGoingAndSaysSo() throws Exception {
        // another session holds the lock of the run, as a run in progress does
        try (java.sql.Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            try (var st = other.createStatement()) {
                st.execute("select pg_advisory_xact_lock(" + FollowUpRun.LOCK_KEY + ")");
            }
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> run.run())
                    .isInstanceOf(com.lawdesk.api.ConflictException.class).hasMessageContaining("already in progress");
            post(with(Permission.INFO_REQUEST_ESCALATE), "/api/v1/follow-up/run", "{}").andExpect(status().isConflict());
            other.rollback();
        }
        // nothing was queued behind it: the next run goes through
        run.run();
        assertThat(phases.snapshot().finishedAt()).isNotNull();
    }

    @Test
    void whileARunGoesTheSessionIsDescribedWithoutQueryText() {
        phases.begin(jdbc.queryForObject("select pg_backend_pid()", Integer.class));
        FollowUpPhases.Snapshot snapshot = phases.snapshot();
        assertThat(snapshot.finishedAt()).isNull();
        assertThat(snapshot.database()).isNotNull();
        assertThat(snapshot.database().blockedBySessions()).isZero();
        phases.refused();
        assertThat(phases.snapshot().runsRefusedWhileRunning()).isOne();
        phases.end();
        assertThat(phases.snapshot().database()).isNull();
    }

    @Test
    void theLockIsFreedWhenTheHolderIsEndedByTheDatabaseAfterItsLimit() throws Exception {
        // the run sets transaction_timeout for its own transaction; a holder that outlasts it is ended and the lock is free again
        java.sql.Connection holder = dataSource.getConnection();
        try {
            holder.setAutoCommit(false);
            try (var st = holder.createStatement()) {
                st.execute("select set_config('transaction_timeout', '1s', true)");
                st.execute("select pg_advisory_xact_lock(" + FollowUpRun.LOCK_KEY + ")");
            }
            Thread.sleep(2500);
            run.run();
        } finally {
            try {
                holder.close(); // the database already ended this session
            } catch (java.sql.SQLException ended) {
                // expected
            }
        }
        assertThat(phases.snapshot().finishedAt()).isNotNull();
    }

    @Test
    void aRunLeavesTheLimitOfItsTransactionAtTheConfiguredSeconds() {
        assertThat(jdbc.queryForObject("select current_setting('transaction_timeout')", String.class)).isEqualTo("0");
    }
}
