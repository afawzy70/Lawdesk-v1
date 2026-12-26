package com.lawdesk.changes;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.lawdesk.api.PageResponse;
import com.lawdesk.security.Permission;

import jakarta.validation.Valid;

/** LD-073: asking for a change, and the administrator's decision. */
@RestController
@RequestMapping("/api/v1")
class ChangeRequestController {

    private final ChangeRequestService service;

    ChangeRequestController(ChangeRequestService service) {
        this.service = service;
    }

    @PostMapping("/change-requests")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    ResponseEntity<ChangeRequests.View> submit(@Valid @RequestBody ChangeRequests.Submit request) {
        ChangeRequests.View created = service.submit(request);
        return ResponseEntity.created(URI.create("/api/v1/change-requests/" + created.id())).body(created);
    }

    @GetMapping("/change-requests")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    PageResponse<ChangeRequests.View> list(@RequestParam(required = false) String status, @RequestParam(required = false) UUID caseId,
            @RequestParam(defaultValue = "false") boolean mine, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return service.list(status, caseId, mine, page, size);
    }

    @GetMapping("/change-requests/{id}")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    ChangeRequests.View get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping("/change-requests/{id}/withdraw")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    ResponseEntity<Void> withdraw(@PathVariable UUID id) {
        service.withdraw(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/change-requests/{id}/approve")
    @PreAuthorize(Permission.Codes.ROLE_MANAGE)
    ChangeRequests.View approve(@PathVariable UUID id, @RequestBody(required = false) ChangeRequests.Approve body) {
        return service.approve(id, body != null && Boolean.TRUE.equals(body.acknowledgeConflict()));
    }

    @PostMapping("/change-requests/{id}/reject")
    @PreAuthorize(Permission.Codes.ROLE_MANAGE)
    ChangeRequests.View reject(@PathVariable UUID id, @Valid @RequestBody ChangeRequests.Reject body) {
        return service.reject(id, body.reason());
    }

    /** The log of every step, for the administrators; it is not part of any case screen. */
    @GetMapping("/change-requests-log")
    @PreAuthorize(Permission.Codes.ROLE_MANAGE)
    PageResponse<ChangeRequests.Event> log(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return service.events(page, size);
    }

    @GetMapping("/change-requests/eligibility")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    java.util.Map<String, Boolean> eligibility(@RequestParam UUID caseId) {
        return java.util.Map.of("mayRequest", service.mayRequest(caseId));
    }

    @GetMapping("/cases/{caseId}/hidden-items")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    List<ChangeRequests.HiddenItem> hidden(@PathVariable UUID caseId) {
        return service.hiddenIn(caseId);
    }
}
