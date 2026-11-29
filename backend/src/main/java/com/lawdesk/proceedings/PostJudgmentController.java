package com.lawdesk.proceedings;

import java.net.URI;
import java.util.UUID;

import jakarta.validation.Valid;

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
 * LD-061. Reading needs JUDGMENT_VIEW and writing JUDGMENT_MANAGE, the permissions of the judgment itself: the separate
 * post-judgment authorities of the design wait for the owner's allocation (D-09), so nothing is granted anew here.
 */
@RestController
@RequestMapping("/api/v1/judgments/{id}/post-judgment")
class PostJudgmentController {

    private final PostJudgmentService service;

    PostJudgmentController(PostJudgmentService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(Permission.Codes.JUDGMENT_VIEW)
    PostJudgmentRequests.View get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping
    @PreAuthorize(Permission.Codes.JUDGMENT_MANAGE)
    ResponseEntity<PostJudgmentRequests.View> register(@PathVariable UUID id) {
        return ResponseEntity.created(URI.create("/api/v1/judgments/" + id + "/post-judgment")).body(service.register(id));
    }

    @PostMapping("/litigants")
    @PreAuthorize(Permission.Codes.JUDGMENT_MANAGE)
    PostJudgmentRequests.View addLitigant(@PathVariable UUID id, @Valid @RequestBody PostJudgmentRequests.Litigant request) {
        return service.addLitigant(id, request);
    }

    @PutMapping("/litigants/{litigantId}/deadline-draft")
    @PreAuthorize(Permission.Codes.JUDGMENT_MANAGE)
    PostJudgmentRequests.View saveDraft(@PathVariable UUID id, @PathVariable UUID litigantId,
            @Valid @RequestBody PostJudgmentRequests.Draft request) {
        return service.saveDraft(id, litigantId, request);
    }

    @PostMapping("/litigants/{litigantId}/deadline-draft/void")
    @PreAuthorize(Permission.Codes.JUDGMENT_MANAGE)
    PostJudgmentRequests.View voidDraft(@PathVariable UUID id, @PathVariable UUID litigantId,
            @Valid @RequestBody PostJudgmentRequests.Void request) {
        return service.voidDraft(id, litigantId, request);
    }
}
