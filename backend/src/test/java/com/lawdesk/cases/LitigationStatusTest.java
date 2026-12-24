package com.lawdesk.cases;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

/** LD-076: the status list is the approved one: 36 statuses, 7 main statuses and 88 transitions. */
class LitigationStatusTest {

    @Test
    void holdsTheApprovedListAndNothingElse() {
        assertThat(LitigationStatus.values()).hasSize(36);
        assertThat(LitigationStatus.Main.values()).hasSize(7);
        assertThat(Arrays.stream(LitigationStatus.values()).mapToInt(s -> s.next().size()).sum()).isEqualTo(88);
        assertThat(Arrays.stream(LitigationStatus.values()).map(LitigationStatus::code).distinct()).hasSize(36);
        assertThat(LitigationStatus.NEW.code()).isEqualTo("CS-01");
        assertThat(LitigationStatus.ARCHIVED.code()).isEqualTo("CS-36");
    }

    @Test
    void onlyTheArchiveIsFinalAndNothingLeavesIt() {
        assertThat(Arrays.stream(LitigationStatus.values()).filter(LitigationStatus::isFinal)).containsExactly(LitigationStatus.ARCHIVED);
        assertThat(LitigationStatus.ARCHIVED.next()).isEmpty();
    }

    @Test
    void theStatusesThatNeedTheNextSessionAndTheStatusesOfWaitingAreThoseOfTheList() {
        assertThat(codes(Arrays.stream(LitigationStatus.values()).filter(LitigationStatus::needsNextHearing).toList()))
                .containsExactlyInAnyOrder("CS-07", "CS-08", "CS-09", "CS-10", "CS-11", "CS-12", "CS-13", "CS-14", "CS-15", "CS-16", "CS-17", "CS-18");
        assertThat(codes(Arrays.stream(LitigationStatus.values()).filter(LitigationStatus::isWaiting).toList()))
                .containsExactlyInAnyOrder("CS-06", "CS-08", "CS-11", "CS-12", "CS-14");
    }

    @Test
    void theTransitionsAreTheApprovedOnes() {
        assertThat(LitigationStatus.ACTIVE.next()).hasSize(16).contains(LitigationStatus.ADJOURNED, LitigationStatus.RESERVED_FOR_JUDGMENT)
                .doesNotContain(LitigationStatus.ARCHIVED, LitigationStatus.JUDGMENT_ISSUED);
        assertThat(LitigationStatus.RESERVED_FOR_JUDGMENT.next()).containsExactlyInAnyOrder(LitigationStatus.JUDGMENT_ISSUED,
                LitigationStatus.JUDGMENT_POSTPONED, LitigationStatus.REOPENED_FOR_PLEADING);
        assertThat(LitigationStatus.NEW.canChangeTo(LitigationStatus.ASSIGNED)).isTrue();
        assertThat(LitigationStatus.NEW.canChangeTo(LitigationStatus.ACTIVE)).isFalse();
        assertThat(LitigationStatus.APPEALED.next()).containsExactlyInAnyOrder(LitigationStatus.DRAFTING, LitigationStatus.FILED);
    }

    @Test
    void everyStatusCanReachTheArchive() {
        for (LitigationStatus start : LitigationStatus.values()) {
            Set<LitigationStatus> seen = new java.util.HashSet<>(Set.of(start));
            java.util.ArrayDeque<LitigationStatus> queue = new java.util.ArrayDeque<>(seen);
            while (!queue.isEmpty()) {
                for (LitigationStatus next : queue.poll().next()) {
                    if (seen.add(next)) {
                        queue.add(next);
                    }
                }
            }
            assertThat(seen).as(start.name()).contains(LitigationStatus.ARCHIVED);
        }
    }

    private static Set<String> codes(List<LitigationStatus> statuses) {
        return statuses.stream().map(LitigationStatus::code).collect(Collectors.toSet());
    }
}
