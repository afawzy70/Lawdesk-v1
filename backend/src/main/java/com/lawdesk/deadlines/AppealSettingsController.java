package com.lawdesk.deadlines;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.lawdesk.security.Permission;

/**
 * LD-063, program document section 4: the entries of the "appeal deadline settings" screen. Only the system administrator and
 * the legal affairs manager reach them. No entry can be activated and nothing reads them to calculate a date.
 */
@RestController
@RequestMapping("/api/v1/appeal-deadline-settings")
class AppealSettingsController {

    enum Level {
        FIRST_INSTANCE, APPEAL, CASSATION
    }

    enum AppealType {
        APPEAL, CASSATION, RECONSIDERATION
    }

    enum ClaimType {
        ALL, ORDINARY, URGENT, ADMINISTRATIVE, LABOUR
    }

    enum StartBasis {
        JUDGMENT_DATE, NOTIFICATION
    }

    enum Status {
        DRAFT, SUSPENDED
    }

    /** {@code version} is null for a new entry and the stored version for a change. */
    record Input(@NotNull Level judgmentLevel, @NotNull AppealType appealType, @NotNull ClaimType claimType,
            @NotNull @Min(1) @Max(3650) Integer periodDays, @NotNull StartBasis startBasis,
            @NotBlank @Size(max = 1000) String legalReference, @NotNull LocalDate effectiveFrom, LocalDate effectiveTo,
            @NotNull Status status, @PositiveOrZero Long version) {
    }

    record Entry(UUID id, String judgmentLevel, String appealType, String claimType, int periodDays, String startBasis,
            String legalReference, LocalDate effectiveFrom, LocalDate effectiveTo, String status, long version) {
    }

    record Version(long version, String judgmentLevel, String appealType, String claimType, int periodDays, String startBasis,
            String legalReference, LocalDate effectiveFrom, LocalDate effectiveTo, String status, Instant changedAt, String changedByName) {
    }

    private final AppealSettingsService service;

    AppealSettingsController(AppealSettingsService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(Permission.Codes.DEADLINE_VIEW)
    List<Entry> list() {
        return service.list();
    }

    @GetMapping("/{id}/versions")
    @PreAuthorize(Permission.Codes.DEADLINE_VIEW)
    List<Version> versions(@PathVariable UUID id) {
        return service.versions(id);
    }

    @PostMapping
    @PreAuthorize(Permission.Codes.DEADLINE_MANAGE)
    ResponseEntity<Entry> create(@Valid @RequestBody Input input) {
        return ResponseEntity.status(201).body(service.create(input));
    }

    @PutMapping("/{id}")
    @PreAuthorize(Permission.Codes.DEADLINE_MANAGE)
    Entry update(@PathVariable UUID id, @Valid @RequestBody Input input) {
        return service.update(id, input);
    }

    static Entry entry(ResultSet rs) throws SQLException {
        return new Entry(rs.getObject("id", UUID.class), rs.getString("judgment_level"), rs.getString("appeal_type"),
                rs.getString("claim_type"), rs.getInt("period_days"), rs.getString("start_basis"), rs.getString("legal_reference"),
                rs.getObject("effective_from", LocalDate.class), rs.getObject("effective_to", LocalDate.class), rs.getString("status"),
                rs.getLong("version"));
    }

    static Version version(ResultSet rs) throws SQLException {
        return new Version(rs.getLong("version"), rs.getString("judgment_level"), rs.getString("appeal_type"), rs.getString("claim_type"),
                rs.getInt("period_days"), rs.getString("start_basis"), rs.getString("legal_reference"),
                rs.getObject("effective_from", LocalDate.class), rs.getObject("effective_to", LocalDate.class), rs.getString("status"),
                rs.getObject("changed_at", OffsetDateTime.class).toInstant(), rs.getString("display_name"));
    }
}
