package com.lawdesk.cases;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Bodies of the case status API (LD-076). */
final class LitigationStatusRequests {

    private LitigationStatusRequests() {
    }

    /** {@code POST /api/v1/cases/{id}/litigation-status}: the status to move to and what that status asks for. */
    record Change(
            @NotNull @Pattern(regexp = LitigationStatus.PATTERN) String status,
            /** Required by the statuses that need the next session. */
            LocalDate nextHearingOn,
            /** Required by the statuses of waiting: who must act, and by when. */
            @Size(max = 200) String waitingParty,
            LocalDate waitingUntil,
            @Size(max = 1000) String note,
            /** An administrator may leave the approved transitions, with the reason. */
            @Size(max = 500) String overrideReason,
            @NotNull Long version,
            /** The case still has open items and the member has seen them (as when a case is closed). */
            Boolean acknowledgeOpenItems) {

        Change {
            waitingParty = Text.trimToNull(waitingParty);
            note = Text.trimToNull(note);
            overrideReason = Text.trimToNull(overrideReason);
        }
    }

    /** One recorded change; {@code fromStatus} is null for the first recording. */
    record Entry(UUID id, UUID caseId, String fromStatus, String toStatus, Instant changedAt, UUID changedBy,
            String changedByName, LocalDate nextHearingOn, String waitingParty, LocalDate waitingUntil, String note,
            String overrideReason) {
    }

    /** One status of the approved list with the statuses an ordinary change may lead to. */
    record Reference(String status, String code, String main, @JsonProperty("final") boolean isFinal,
            boolean needsNextHearing, boolean waiting, List<String> next) {

        static Reference of(LitigationStatus status) {
            return new Reference(status.name(), status.code(), status.main().name(), status.isFinal(),
                    status.needsNextHearing(), status.isWaiting(), status.next().stream().map(Enum::name).toList());
        }
    }
}
