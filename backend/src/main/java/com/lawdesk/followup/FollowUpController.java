package com.lawdesk.followup;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.lawdesk.security.Permission;

/** Runs the follow-up now (the scheduled run does the same every hour); a holder of the escalation permission only. */
@RestController
@RequestMapping("/api/v1/follow-up")
class FollowUpController {

    private final FollowUpRun run;
    private final FollowUpPhases phases;

    FollowUpController(FollowUpRun run, FollowUpPhases phases) {
        this.run = run;
        this.phases = phases;
    }

    @PostMapping("/run")
    @PreAuthorize(Permission.Codes.INFO_REQUEST_ESCALATE)
    FollowUpRun.Result run() {
        return run.run();
    }

    /** The length of each phase of the latest run, and the phase running now; names and seconds only. */
    @GetMapping("/last-run")
    @PreAuthorize(Permission.Codes.INFO_REQUEST_ESCALATE)
    FollowUpPhases.Snapshot lastRun() {
        return phases.snapshot();
    }
}
