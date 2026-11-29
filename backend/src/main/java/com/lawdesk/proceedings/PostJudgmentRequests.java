package com.lawdesk.proceedings;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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

    enum AppealDecision {
        APPEAL, NOT_APPEAL
    }

    /** Reason and approver are mandatory for a decision not to appeal (program document section 2). */
    record Decision(@NotNull AppealDecision decision, @Size(max = 2000) String reason, @Size(max = 200) String approverName,
            @NotNull @PastOrPresent LocalDate decidedOn) {
    }

    /**
     * Either {@code existingProceedingId} (the next-level proceeding already recorded) or the court, number, year and filing date
     * of a new one.
     */
    record Appeal(@NotNull UUID litigantId, UUID existingProceedingId, UUID courtId, @Size(max = 32) String courtCaseNumber,
            @Min(1900) @Max(2100) Integer courtCaseYear, @PastOrPresent LocalDate filedOn, UUID circuitId,
            @Size(max = 1000) String note) {
    }

    record AppealDocument(@NotNull UUID documentId) {
    }

    record DecisionView(String decision, String reason, String approverName, LocalDate decidedOn, Instant recordedAt, UUID recordedBy) {
    }

    record DocumentView(UUID documentId, String title) {
    }

    record AppealView(UUID id, UUID litigantId, String appealType, UUID proceedingId, String courtCaseNumber, int courtCaseYear,
            String courtNameAr, String courtNameEn, String circuitName, LocalDate filedOn, String citraCapacity,
            String note, String status, String voidReason, long version, List<DocumentView> documents) {
    }

    /** A proceeding of the next level that attacks the judged one and has no recorded appeal yet. */
    record LinkableView(UUID proceedingId, String courtCaseNumber, int courtCaseYear, LocalDate filingDate) {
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
            List<HistoryView> history, List<DecisionView> decisions, List<AppealView> appeals, List<LinkableView> linkable) {
    }
}
