package com.lawdesk.proceedings;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;

/** Bodies of the attendance and service record of a judgment (LD-070). Facts only; nothing is calculated from them. */
final class AttendanceRequests {

    private AttendanceRequests() {
    }

    enum Attendance {
        PRESENT, ABSENT
    }

    /** The event said to start the litigant's appeal period, as the user states it. */
    enum StartEvent {
        JUDGMENT_DATE, NOTIFICATION, OTHER
    }

    /** {@code casePartyId} is null for the authority when the case lists no party for it. */
    record Entry(UUID casePartyId, Attendance attendance, @PastOrPresent LocalDate servedOn, StartEvent startEvent,
            @Size(max = 500) String startEventNote, UUID proofDocumentId) {

        Entry {
            startEventNote = startEventNote == null || startEventNote.isBlank() ? null : startEventNote.strip();
        }

        boolean empty() {
            return attendance == null && servedOn == null && startEvent == null && startEventNote == null
                    && proofDocumentId == null;
        }
    }

    record Entries(@NotEmpty @Size(max = 500) List<@NotNull @Valid Entry> entries) {
    }

    /** A litigant with what was last recorded; {@code former} marks a party that has since left the case. */
    record View(UUID casePartyId, String partyName, String role, boolean former, Attendance attendance, LocalDate servedOn,
            StartEvent startEvent, String startEventNote, UUID proofDocumentId, String proofFileName, Instant recordedAt,
            String recordedByName) {
    }
}
