package com.lawdesk.cases;

import jakarta.validation.Valid;

import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.lawdesk.api.PageResponse;
import com.lawdesk.security.Permission;

/** LD-068: the review of a case, the cases waiting for it and the period after which one is late. */
@RestController
class CaseReviewController {

    private final CaseReviewService service;

    CaseReviewController(CaseReviewService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/cases/{id}/review")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    CaseReviewService.Review view(@PathVariable String id) {
        return service.view(Text.id(id, "case"));
    }

    @PostMapping("/api/v1/cases/{id}/review/submissions")
    @PreAuthorize(Permission.Codes.CASE_EDIT)
    CaseReviewService.Review submit(@PathVariable String id, @Valid @RequestBody CaseReviewService.Submit request) {
        return service.submit(Text.id(id, "case"), request);
    }

    @PostMapping("/api/v1/cases/{id}/review/decisions")
    @PreAuthorize(Permission.Codes.CASE_REVIEW)
    CaseReviewService.Review decide(@PathVariable String id, @Valid @RequestBody CaseReviewService.Decide request) {
        return service.decide(Text.id(id, "case"), request);
    }

    @GetMapping("/api/v1/case-reviews")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    PageResponse<CaseReviewService.Queued> queue(@RequestParam(defaultValue = "PENDING") String state, Pageable pageable) {
        return service.queue(state, pageable);
    }

    @GetMapping("/api/v1/case-reviews/settings")
    @PreAuthorize(Permission.Codes.CASE_REVIEW)
    CaseReviewService.Settings settings() {
        return service.settings();
    }

    @PutMapping("/api/v1/case-reviews/settings")
    @PreAuthorize(Permission.Codes.CASE_REVIEW)
    CaseReviewService.Settings save(@Valid @RequestBody CaseReviewService.Settings settings) {
        return service.save(settings);
    }
}
