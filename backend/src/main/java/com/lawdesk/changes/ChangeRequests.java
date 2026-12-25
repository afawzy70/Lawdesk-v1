package com.lawdesk.changes;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Bodies of the change-request API (LD-073). */
final class ChangeRequests {

    private ChangeRequests() {
    }

    record Proposal(@NotBlank @Size(max = 40) String field, @NotNull @Size(max = 4000) String proposed) {
    }

    record Submit(
            @NotNull ChangeKind kind,
            @NotBlank @Size(max = 12) String targetType,
            @NotNull UUID targetId,
            @NotNull UUID caseId,
            @Size(max = 10) List<@NotNull @Valid Proposal> changes,
            @NotBlank @Size(min = 10, max = 500) String reason,
            UUID supportingDocumentId) {
    }

    record Reject(@NotBlank @Size(min = 10, max = 500) String reason) {
    }

    record Approve(Boolean acknowledgeConflict) {
    }

    /** {@code currentLabel}/{@code proposedLabel}: a readable form of a value that is an id (a court's name); empty otherwise. */
    record Change(String field, String current, String proposed, String currentLabel, String proposedLabel) {
    }

    /** {@code targetChanged}: the record changed after the request was written; the administrator is warned before approving. */
    record View(UUID id, long number, ChangeKind kind, String targetType, UUID targetId, UUID caseId, String caseReferenceNo,
            List<Change> changes, String reason, UUID supportingDocumentId, String status, UUID requestedBy,
            String requestedByName, Instant requestedAt, UUID decidedBy, Instant decidedAt, String decisionReason,
            Instant appliedAt, String lastApplyError, boolean targetChanged) {
    }

    record Event(long id, UUID requestId, long number, String event, UUID actorId, Instant at, String note) {
    }

    record HiddenItem(String targetType, UUID id, Instant hiddenAt, UUID openRequestId, boolean mayRequest) {
    }
}
