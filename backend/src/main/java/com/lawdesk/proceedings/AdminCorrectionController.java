package com.lawdesk.proceedings;

import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.lawdesk.security.AdminOverride;
import com.lawdesk.security.CurrentActor;
import com.lawdesk.security.Permission;

import jakarta.validation.Valid;

/**
 * LD-076: the corrections only a system administrator makes. Each is its own action with a reason and a confirmation in the
 * body; it opens the administrator's override for its own call (so the case-membership rule and the logging apply as in
 * administrator mode) and closes it afterwards. No database rule is disabled.
 */
@RestController
class AdminCorrectionController {

    private final AdminCorrectionService service;
    private final CurrentActor currentActor;

    AdminCorrectionController(AdminCorrectionService service, CurrentActor currentActor) {
        this.service = service;
        this.currentActor = currentActor;
    }

    /** The number of a stage: the court, the number and the year. One number per court, year and stage stays the rule. */
    @PostMapping("/api/v1/admin/corrections/proceedings/{id}/case-number")
    @PreAuthorize(Permission.Codes.ROLE_MANAGE)
    ProceedingRequests.Response caseNumber(@PathVariable UUID id, @Valid @RequestBody AdminCorrectionRequests.CaseNumber body) {
        return overridden(body.reason(), () -> service.correctNumber(id, body));
    }

    /** A stage recorded wrongly: its place on the ladder, or the mark that the stages before it are not in the system. */
    @PostMapping("/api/v1/admin/corrections/proceedings/{id}/stage")
    @PreAuthorize(Permission.Codes.ROLE_MANAGE)
    ProceedingRequests.Response stage(@PathVariable UUID id, @Valid @RequestBody AdminCorrectionRequests.StageFix body) {
        return overridden(body.reason(), () -> service.correctStage(id, body));
    }

    /** A case that starts at an appeal or a cassation, its earlier stages marked as not recorded in the system. */
    @PostMapping("/api/v1/admin/corrections/cases/{caseId}/unrecorded-start")
    @PreAuthorize(Permission.Codes.ROLE_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    ProceedingRequests.Response unrecordedStart(@PathVariable UUID caseId,
            @Valid @RequestBody AdminCorrectionRequests.UnrecordedStart body) {
        return overridden(body.reason(), () -> service.startUnrecorded(caseId, body));
    }

    /** The only way to change a judgment that has a post-judgment record. */
    @PostMapping("/api/v1/admin/corrections/judgments/{id}/frozen")
    @PreAuthorize(Permission.Codes.ROLE_MANAGE)
    AdminCorrectionRequests.JudgmentFixed frozenJudgment(@PathVariable UUID id,
            @Valid @RequestBody AdminCorrectionRequests.JudgmentFix body) {
        return overridden(body.reason(), () -> service.correctJudgment(id, body));
    }

    private <T> T overridden(String reason, Supplier<T> action) {
        return AdminOverride.run(currentActor.require().id(), reason.strip(), action);
    }
}
