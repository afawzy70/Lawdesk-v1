package com.lawdesk.legaldocs;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Requests and answers of the memo and correspondence register (LD-055, requirements section 12; filing LD-070). */
final class LegalDocumentRequests {

    private LegalDocumentRequests() {
    }

    /** The data of a memo or letter; {@code version} is required when changing one. */
    record Body(String title, UUID categoryId, LocalDate documentDate, String issuer, String addressee,
            UUID responsibleMemberId, String description, UUID documentId, Long version, LocalDate dueOn, UUID hearingId,
            List<UUID> claimIds, List<UUID> defenseIds) {
    }

    /** A note for a transition (the reason for returning or reopening, the approval note). */
    record Note(String note, Long version) {
    }

    /** The record that a document was sent: a user's statement, not a delivery by a system. */
    record SentRecord(LocalDate sentOn, String method, String reference, Long version) {
    }

    /** The record that a memo or pleading was filed: the day and the document of the case that proves it. */
    record FiledRecord(LocalDate filedOn, UUID proofDocumentId, String reference, Long version) {
    }

    /** Days before a memo's due date when its member is told; null: nobody is told. */
    record AlertSettings(Integer leadDays) {
    }

    record View(UUID id, UUID caseId, String caseReferenceNo, String caseTitle, UUID categoryId, String categoryLabelAr,
            String categoryLabelEn, String title, LocalDate documentDate, String issuer, String addressee,
            UUID responsibleMemberId, String responsibleMemberName, String description, UUID documentId,
            String documentFileName, Integer documentVersionNo, String status, UUID submittedBy, Instant submittedAt,
            UUID approvedBy, String approvedByName, Instant approvedAt, String approvalNote, boolean sentRecorded,
            LocalDate sentOn, String sentMethod, String sentReference, UUID sentRecordedBy, Instant sentRecordedAt,
            boolean sentViaIntegration, Instant archivedAt, long version, Instant createdAt, UUID createdBy,
            Instant updatedAt, boolean filable, LocalDate filedOn, UUID proofDocumentId, String proofFileName,
            String filingReference, LocalDate dueOn, UUID hearingId, LocalDate hearingDate, List<UUID> claimIds,
            List<UUID> defenseIds) {
    }

    record Event(UUID id, String fromStatus, String toStatus, String note, Instant createdAt, UUID createdBy,
            String createdByName) {
    }
}
