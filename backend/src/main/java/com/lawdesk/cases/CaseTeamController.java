package com.lawdesk.cases;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.lawdesk.security.Permission;

/** LD-067: the members assigned to a case, their history, and the open work of a member (for handing it over). */
@RestController
class CaseTeamController {

    private final CaseTeamService service;

    CaseTeamController(CaseTeamService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/cases/{id}/assignments")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    List<CaseTeamService.Assignment> history(@PathVariable String id) {
        return service.history(Text.id(id, "case"));
    }

    @PostMapping("/api/v1/cases/{id}/assignments")
    @PreAuthorize(Permission.Codes.ASSIGN_CASE)
    @ResponseStatus(HttpStatus.CREATED)
    List<CaseTeamService.Assignment> add(@PathVariable String id, @Valid @RequestBody CaseTeamService.NewMember request) {
        return service.add(Text.id(id, "case"), request);
    }

    @DeleteMapping("/api/v1/cases/{id}/assignments/{assignmentId}")
    @PreAuthorize(Permission.Codes.ASSIGN_CASE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void end(@PathVariable String id, @PathVariable String assignmentId) {
        service.end(Text.id(id, "case"), Text.id(assignmentId, "assignment"));
    }

    @GetMapping("/api/v1/cases/{id}/assignments/open-items")
    @PreAuthorize(Permission.Codes.ASSIGN_CASE)
    CaseTeamService.OpenItems openItems(@PathVariable String id, @RequestParam(required = false) String memberId) {
        // The service answers for the case first, so an outsider learns nothing from a missing parameter.
        return service.openItems(Text.id(id, "case"), memberId);
    }
}
