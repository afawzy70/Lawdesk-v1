package com.lawdesk.cases;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.lawdesk.security.Permission;

import jakarta.validation.Valid;

/** The approved case statuses and the change of a case's status (LD-076). */
@RestController
class LitigationStatusController {

    private final LitigationStatusService service;

    LitigationStatusController(LitigationStatusService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/litigation-statuses")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    List<LitigationStatusRequests.Reference> reference() {
        return service.reference();
    }

    @PostMapping("/api/v1/cases/{id}/litigation-status")
    @PreAuthorize(Permission.Codes.CASE_STATUS_CHANGE)
    LegalCase change(@PathVariable String id, @Valid @RequestBody LitigationStatusRequests.Change request) {
        return service.change(Text.id(id, "case"), request);
    }

    @GetMapping("/api/v1/cases/{id}/litigation-status/history")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    List<LitigationStatusRequests.Entry> history(@PathVariable String id) {
        return service.history(Text.id(id, "case"));
    }
}
