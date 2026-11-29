package com.lawdesk.proceedings;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** Bodies of the post-judgment API (LD-061). */
final class PostJudgmentRequests {

    private PostJudgmentRequests() {
    }

    enum StartBasis {
        JUDGMENT_DATE, NOTIFICATION
    }

    record Litigant(@NotNull UUID partyId, @NotBlank @Size(max = 1000) String reason) {
    }

    /** {@code version} is null to create the litigant's draft and the stored version to change it. */
    record Draft(@NotNull @PastOrPresent LocalDate startOn, @NotNull StartBasis startBasis, @Size(max = 1000) String note,
            @PositiveOrZero Long version) {
    }

    record Void(@NotBlank @Size(max = 1000) String reason, @NotNull @PositiveOrZero Long version) {
    }

    record DraftView(UUID id, LocalDate startOn, String startBasis, String note, String legalBasisStatus, long version, Instant updatedAt) {
    }

    record LitigantView(UUID id, String kind, UUID partyId, String name, String position, String addedReason, DraftView draft) {
    }

    record HistoryView(String fromStatus, String toStatus, Instant changedAt, UUID changedBy) {
    }

    /** A party of the case that is an opponent and not yet a litigant of this judgment. */
    record CandidateView(UUID partyId, String name) {
    }

    /**
     * When {@code registered} is false only {@code blockedBy} matters: the rule that refuses registration, or null.
     * {@code appealType} is the filing that can follow the judged stage, null after cassation. No end date exists anywhere here.
     */
    record View(UUID judgmentId, boolean registered, String blockedBy, String appealType, String proceduralStatus, String citraDecision,
            String judicialStatus, long version, List<LitigantView> litigants, List<CandidateView> candidates,
            List<HistoryView> history) {
    }
}
