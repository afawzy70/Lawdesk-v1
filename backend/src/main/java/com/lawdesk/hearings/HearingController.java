package com.lawdesk.hearings;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.lawdesk.api.PageResponse;
import com.lawdesk.security.Permission;

/** Hearings of proceedings and the hearing calendar, LD-024 (docs/delivery/PHASE-5-ACCEPTANCE.md). */
@RestController
@RequestMapping("/api/v1")
class HearingController {

    private final HearingService service;

    HearingController(HearingService service) {
        this.service = service;
    }

    @PostMapping("/proceedings/{proceedingId}/hearings")
    @PreAuthorize(Permission.Codes.HEARING_MANAGE)
    ResponseEntity<HearingRequests.Response> create(@PathVariable UUID proceedingId,
            @Valid @RequestBody HearingRequests.Create request) {
        HearingRequests.Response created = service.create(proceedingId, request);
        return ResponseEntity.created(ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/v1/hearings/{id}").buildAndExpand(created.id()).toUri()).body(created);
    }

    @GetMapping("/hearings")
    @PreAuthorize(Permission.Codes.HEARING_VIEW)
    PageResponse<HearingRequests.Response> calendar(@RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) HearingStatus status,
            Pageable pageable) {
        return PageResponse.from(service.calendar(from, to, status, pageable));
    }

    /** The follow-up list: adjourned hearings the court gave no next date (requirements section 7). */
    @GetMapping("/hearings/follow-up")
    @PreAuthorize(Permission.Codes.HEARING_VIEW)
    PageResponse<HearingRequests.Response> followUp(Pageable pageable) {
        return PageResponse.from(service.followUp(pageable));
    }

    @GetMapping("/cases/{caseId}/hearings")
    @PreAuthorize(Permission.Codes.HEARING_VIEW)
    PageResponse<HearingRequests.Response> forCase(@PathVariable UUID caseId, Pageable pageable) {
        return PageResponse.from(service.forCase(caseId, pageable));
    }

    @GetMapping("/hearings/{id}")
    @PreAuthorize(Permission.Codes.HEARING_VIEW)
    HearingRequests.Response get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PutMapping("/hearings/{id}")
    @PreAuthorize(Permission.Codes.HEARING_MANAGE)
    HearingRequests.Response update(@PathVariable UUID id, @Valid @RequestBody HearingRequests.Update request) {
        return service.update(id, request);
    }

    @PostMapping("/hearings/{id}/reassign")
    @PreAuthorize(Permission.Codes.HEARING_MANAGE)
    HearingRequests.Response reassign(@PathVariable UUID id, @Valid @RequestBody HearingRequests.Reassign request) {
        return service.reassign(id, request);
    }

    /** LD-069: the requests of assistants awaiting the caller's decision, of one case when given. */
    @GetMapping("/hearings/assignee-requests")
    @PreAuthorize(Permission.Codes.ASSIGN_CASE)
    List<AssigneeRequests.Pending> assigneeRequests(@RequestParam(required = false) UUID caseId) {
        return service.pendingAssignees(caseId);
    }

    @PostMapping("/hearings/assignee-requests/{requestId}/decision")
    @PreAuthorize(Permission.Codes.ASSIGN_CASE)
    ResponseEntity<Void> decideAssignee(@PathVariable UUID requestId,
            @Valid @RequestBody HearingRequests.AssigneeDecision decision) {
        service.decideAssignee(requestId, decision);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/hearings/{id}/next-hearing")
    @PreAuthorize(Permission.Codes.HEARING_MANAGE)
    ResponseEntity<HearingRequests.Response> nextHearing(@PathVariable UUID id,
            @Valid @RequestBody HearingRequests.NextHearing request) {
        HearingRequests.Response created = service.scheduleNext(id, request);
        return ResponseEntity.created(ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/v1/hearings/{id}").buildAndExpand(created.id()).toUri()).body(created);
    }

    @PostMapping("/hearings/{id}/result")
    @PreAuthorize(Permission.Codes.HEARING_MANAGE)
    HearingRequests.Response result(@PathVariable UUID id, @Valid @RequestBody HearingRequests.Result request) {
        return service.recordResult(id, request);
    }
}
