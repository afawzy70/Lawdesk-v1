package com.lawdesk.complaints;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** Bodies of the complaint API (LD-064). */
final class ComplaintRequests {

    private ComplaintRequests() {
    }

    enum RespondentKind {
        PERSON, ENTITY
    }

    enum RequestKind {
        DOCUMENTS, TECHNICAL_REPORT, WITNESSES, OTHER
    }

    enum DocumentCategory {
        COMPLAINT_COPY, ATTACHMENT, MEMO, DECISION_COPY
    }

    enum Grievance {
        GRIEVANCE, NO_GRIEVANCE
    }

    record Respondent(@NotBlank @Size(max = 500) String name, @NotNull RespondentKind kind, @Size(max = 64) String identifier) {
    }

    /** {@code respondents} is read on creation only and {@code version} on change only. */
    record Complaint(@Size(max = 64) String prosecutionNumber, @Min(1900) @Max(2100) Integer prosecutionYear,
            @NotBlank @Size(max = 200) String prosecution, @NotNull @PastOrPresent LocalDate submittedOn,
            @NotBlank @Size(max = 4000) String incidentSummary, @NotNull @PastOrPresent LocalDate incidentOn,
            @NotBlank @Size(max = 2000) String legalQualification, @NotNull UUID researcherId,
            @Size(max = 50) List<@Valid @NotNull Respondent> respondents, @PositiveOrZero Long version) {
    }

    record Reason(@NotBlank @Size(max = 1000) String reason) {
    }

    record Access(@NotNull UUID userId) {
    }

    record Session(@NotNull @PastOrPresent LocalDate heldOn, @NotBlank @Size(max = 1000) String attendees,
            @NotBlank @Size(max = 4000) String proceedings, LocalDate nextOn, @Size(max = 2000) String requiredBefore) {
    }

    record ProsecutionRequest(@NotNull RequestKind kind, @NotBlank @Size(max = 2000) String description,
            @NotNull @PastOrPresent LocalDate requestedOn) {
    }

    record Response(@NotNull @PastOrPresent LocalDate respondedOn, @Size(max = 2000) String note, @NotNull @PositiveOrZero Long version) {
    }

    record ArchiveDecision(@NotBlank @Size(max = 2000) String reason, @NotNull @PastOrPresent LocalDate decidedOn,
            @NotNull @PastOrPresent LocalDate authorityKnewOn, @NotNull UUID decisionDocumentId) {
    }

    record GrievanceDecision(@NotNull Grievance decision, @Size(max = 2000) String reason, @Size(max = 200) String approverName,
            @NotNull @PastOrPresent LocalDate decidedOn) {
    }

    record Close(@NotNull @PositiveOrZero Long version) {
    }

    record Referral(@PastOrPresent LocalDate referredOn, UUID courtId, @Size(max = 32) String courtCaseNumber,
            @Size(max = 4000) String charges, @PositiveOrZero Long version) {
    }

    record Summary(UUID id, String internalNumber, String prosecutionNumber, Integer prosecutionYear, String prosecution,
            LocalDate submittedOn, String status, UUID researcherId, String researcherName) {
    }

    record RespondentView(UUID id, String name, String kind, String identifier, String removedReason) {
    }

    record PersonView(UUID userId, String name) {
    }

    record HistoryView(String fromStatus, String toStatus, Instant changedAt, String changedByName) {
    }

    record SessionView(UUID id, LocalDate heldOn, String attendees, String proceedings, LocalDate nextOn, String requiredBefore) {
    }

    record RequestView(UUID id, String kind, String description, LocalDate requestedOn, LocalDate respondedOn, String responseNote,
            long version) {
    }

    record DocumentView(UUID id, String category, String title, String fileName, String mediaType, int sizeBytes, Instant createdAt) {
    }

    record ArchiveView(String reason, LocalDate decidedOn, LocalDate authorityKnewOn, UUID decisionDocumentId) {
    }

    record GrievanceView(String decision, String reason, String approverName, LocalDate decidedOn) {
    }

    record ReferralView(LocalDate referredOn, UUID courtId, String courtNameAr, String courtNameEn, String courtCaseNumber,
            String charges, long version, List<String> missing) {
    }

    record Detail(Summary summary, String incidentSummary, LocalDate incidentOn, String legalQualification, long version,
            List<RespondentView> respondents, List<PersonView> access, List<HistoryView> history, List<SessionView> sessions,
            List<RequestView> requests, List<DocumentView> documents, ArchiveView archive, GrievanceView grievance,
            ReferralView referral) {
    }
}
