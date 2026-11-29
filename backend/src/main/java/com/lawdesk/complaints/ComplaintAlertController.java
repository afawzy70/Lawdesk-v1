package com.lawdesk.complaints;

import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.lawdesk.security.Permission;

/** The periods of the complaint alerts and a manual run (LD-065); both for the administrator or the legal affairs manager. */
@RestController
@RequestMapping("/api/v1/complaint-alerts")
class ComplaintAlertController {

    private final ComplaintAlerts alerts;

    ComplaintAlertController(ComplaintAlerts alerts) {
        this.alerts = alerts;
    }

    @GetMapping("/settings")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    ComplaintAlerts.Settings settings() {
        alerts.requireAdministration();
        return alerts.settings();
    }

    @PutMapping("/settings")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    ComplaintAlerts.Settings save(@Valid @RequestBody ComplaintAlerts.Settings settings) {
        return alerts.save(settings);
    }

    @PostMapping("/run")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    ComplaintAlerts.RunResult run() {
        alerts.requireAdministration();
        return alerts.run();
    }
}
