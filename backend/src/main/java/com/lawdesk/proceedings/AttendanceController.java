package com.lawdesk.proceedings;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.lawdesk.security.Permission;

/** Who attended and was served for a judgment (LD-070): reading needs JUDGMENT_VIEW, recording JUDGMENT_MANAGE. */
@RestController
class AttendanceController {

    private final AttendanceService service;

    AttendanceController(AttendanceService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/judgments/{id}/attendance")
    @PreAuthorize(Permission.Codes.JUDGMENT_VIEW)
    List<AttendanceRequests.View> list(@PathVariable UUID id) {
        return service.list(id);
    }

    @PostMapping("/api/v1/judgments/{id}/attendance")
    @PreAuthorize(Permission.Codes.JUDGMENT_MANAGE)
    List<AttendanceRequests.View> record(@PathVariable UUID id, @Valid @RequestBody AttendanceRequests.Entries body) {
        return service.record(id, body);
    }
}
