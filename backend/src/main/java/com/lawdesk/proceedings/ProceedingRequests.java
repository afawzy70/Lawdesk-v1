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
import jakarta.validation.constraints.Size;

import com.lawdesk.courts.CircuitLinks;
import com.lawdesk.courts.Court;

/** Request and response bodies of the proceeding API (LD-019…LD-021). */
final class ProceedingRequests {

    private ProceedingRequests() {
    }

    /** {@code parentProceedingId} is required for appeals and cassations and refused for first instance (422). */
    record Create(
            @NotNull Stage stage,
            @NotNull UUID courtId,
            @NotBlank @Size(max = 32) String courtCaseNumber,
            @NotNull @Min(1900) @Max(2100) Integer courtCaseYear,
            @NotNull @PastOrPresent LocalDate filingDate,
            UUID parentProceedingId,
            /** Optional judicial circuit of the court (LD-060); it must belong to {@code courtId}. */
            UUID circuitId,
            /** LD-076: the capacity of the authority in this stage; optional. */
            List<String> authorityCapacities) {
    }

    /** Stage and parent are fixed once recorded; court, number, year and filing date can be corrected. */
    record Update(
            @NotNull UUID courtId,
            @NotBlank @Size(max = 32) String courtCaseNumber,
            @NotNull @Min(1900) @Max(2100) Integer courtCaseYear,
            @NotNull @PastOrPresent LocalDate filingDate,
            @NotNull Long version,
            /** LD-060: omitted keeps the recorded circuit; a value replaces it; {@code clearCircuit} removes it. */
            UUID circuitId,
            Boolean clearCircuit,
            /** LD-076: replaces the capacities when given (an empty list clears them). */
            List<String> authorityCapacities) {
    }

    record Response(UUID id, UUID caseId, Stage stage, UUID courtId, String courtCode, String courtNameAr,
            String courtNameEn, String courtCaseNumber, int courtCaseYear, LocalDate filingDate,
            UUID parentProceedingId, boolean hasJudgment, long version, Instant createdAt, Instant updatedAt,
            CircuitLinks.CircuitSummary circuit, List<String> authorityCapacities, boolean earlierStagesUnrecorded) {

        static Response of(Proceeding p, Court court, boolean hasJudgment, CircuitLinks.CircuitSummary circuit) {
            return new Response(p.getId(), p.getCaseId(), p.getStage(), p.getCourtId(), court.getCode(),
                    court.getNameAr(), court.getNameEn(), p.getCourtCaseNumber(), p.getCourtCaseYear(),
                    p.getFilingDate(), p.getParentProceedingId(), hasJudgment, p.getVersion(), p.getCreatedAt(),
                    p.getUpdatedAt(), circuit, p.getAuthorityCapacities(), p.isEarlierStagesUnrecorded());
        }
    }
}
