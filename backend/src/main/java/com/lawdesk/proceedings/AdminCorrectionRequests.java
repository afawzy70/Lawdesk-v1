package com.lawdesk.proceedings;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;

/**
 * LD-076: the bodies of the administrator's correction procedures. Each carries the reason and the confirmation the
 * administrator gave on screen; without both nothing happens.
 */
final class AdminCorrectionRequests {

    private AdminCorrectionRequests() {
    }

    record CaseNumber(
            @NotNull UUID courtId,
            @NotBlank @Size(max = 32) String courtCaseNumber,
            @NotNull @Min(1900) @Max(2100) Integer courtCaseYear,
            @NotNull Long version,
            @NotBlank @Size(min = 10, max = 500) String reason,
            @AssertTrue Boolean confirm) {
    }

    /** {@code earlierStagesUnrecorded}: the stage starts the case because the stages before it were never recorded. */
    record StageFix(
            @NotNull Stage stage,
            UUID parentProceedingId,
            Boolean earlierStagesUnrecorded,
            List<String> authorityCapacities,
            @NotNull Long version,
            @NotBlank @Size(min = 10, max = 500) String reason,
            @AssertTrue Boolean confirm) {
    }

    record UnrecordedStart(
            @NotNull Stage stage,
            @NotNull UUID courtId,
            @NotBlank @Size(max = 32) String courtCaseNumber,
            @NotNull @Min(1900) @Max(2100) Integer courtCaseYear,
            @NotNull @PastOrPresent LocalDate filingDate,
            List<String> authorityCapacities,
            @NotBlank @Size(min = 10, max = 500) String reason,
            @AssertTrue Boolean confirm) {
    }

    record JudgmentFix(
            @NotNull @PastOrPresent LocalDate judgmentDate,
            @NotNull Outcome outcome,
            @NotNull EffectOnAuthority effectOnAuthority,
            @Size(max = 4000) String summary,
            @JsonProperty("final") Boolean finalJudgment,
            @NotNull Long version,
            @NotBlank @Size(min = 10, max = 500) String reason,
            @AssertTrue Boolean confirm) {
    }

    /** What the correction did to the period drafts and who was told. */
    record JudgmentFixed(JudgmentRequests.Response judgment, int draftsMoved, int draftsVoided, boolean linkedDeadlineToReview,
            int notified) {
    }
}
