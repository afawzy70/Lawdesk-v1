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
        phases.begin();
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
}
