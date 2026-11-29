package com.lawdesk.complaints;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.data.domain.Pageable;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.lawdesk.api.FieldErrorException;
import com.lawdesk.api.PageResponse;
import com.lawdesk.security.Permission;

/**
 * LD-064. The case permissions open the door; who sees which complaint is decided per complaint by the service (members of
 * the legal department only, and the technical administrator has no access by that role).
 */
@RestController
@RequestMapping("/api/v1/complaints")
class ComplaintController {

    private static final Set<String> STATUSES = Set.of("SUBMITTED", "UNDER_INVESTIGATION", "ARCHIVED", "CLOSED");

    private final ComplaintService service;

    ComplaintController(ComplaintService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    PageResponse<ComplaintRequests.Summary> list(@RequestParam(required = false) String status, Pageable pageable) {
        if (status != null && !STATUSES.contains(status)) {
            throw new FieldErrorException("status", "Pattern");
        }
        return service.list(status, pageable.getPageNumber(), pageable.getPageSize());
    }

    @PostMapping
    @PreAuthorize(Permission.Codes.CASE_EDIT)
    ResponseEntity<ComplaintRequests.Detail> create(@Valid @RequestBody ComplaintRequests.Complaint request) {
        ComplaintRequests.Detail created = service.create(request);
        return ResponseEntity.created(URI.create("/api/v1/complaints/" + created.summary().id())).body(created);
    }

    @GetMapping("/{id}")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    ComplaintRequests.Detail get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PutMapping("/{id}")
    @PreAuthorize(Permission.Codes.CASE_EDIT)
    ComplaintRequests.Detail update(@PathVariable UUID id, @Valid @RequestBody ComplaintRequests.Complaint request) {
        return service.update(id, request);
    }

    @PostMapping("/{id}/respondents")
    @PreAuthorize(Permission.Codes.CASE_EDIT)
    ComplaintRequests.Detail addRespondent(@PathVariable UUID id, @Valid @RequestBody ComplaintRequests.Respondent request) {
        return service.addRespondent(id, request);
    }

    @PostMapping("/{id}/respondents/{respondentId}/remove")
    @PreAuthorize(Permission.Codes.CASE_EDIT)
    ComplaintRequests.Detail removeRespondent(@PathVariable UUID id, @PathVariable UUID respondentId,
            @Valid @RequestBody ComplaintRequests.Reason request) {
        return service.removeRespondent(id, respondentId, request.reason());
    }

    @PostMapping("/{id}/access")
    @PreAuthorize(Permission.Codes.CASE_EDIT)
    ComplaintRequests.Detail grant(@PathVariable UUID id, @Valid @RequestBody ComplaintRequests.Access request) {
        return service.grant(id, request.userId());
    }

    @DeleteMapping("/{id}/access/{userId}")
    @PreAuthorize(Permission.Codes.CASE_EDIT)
    ComplaintRequests.Detail revoke(@PathVariable UUID id, @PathVariable UUID userId) {
        return service.revoke(id, userId);
    }

    @PostMapping("/{id}/sessions")
    @PreAuthorize(Permission.Codes.CASE_EDIT)
    ComplaintRequests.Detail addSession(@PathVariable UUID id, @Valid @RequestBody ComplaintRequests.Session request) {
        return service.addSession(id, request);
    }

    @PostMapping("/{id}/requests")
    @PreAuthorize(Permission.Codes.CASE_EDIT)
    ComplaintRequests.Detail addRequest(@PathVariable UUID id, @Valid @RequestBody ComplaintRequests.ProsecutionRequest request) {
        return service.addRequest(id, request);
    }

    @PutMapping("/{id}/requests/{requestId}/response")
    @PreAuthorize(Permission.Codes.CASE_EDIT)
    ComplaintRequests.Detail respond(@PathVariable UUID id, @PathVariable UUID requestId,
            @Valid @RequestBody ComplaintRequests.Response request) {
        return service.respond(id, requestId, request);
    }

    @PostMapping(path = "/{id}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(Permission.Codes.CASE_EDIT)
    ComplaintRequests.Detail addDocument(@PathVariable UUID id, @RequestParam ComplaintRequests.DocumentCategory category,
            @RequestPart(name = "file", required = false) MultipartFile file,
            @RequestParam(name = "title", required = false) String title) {
        return service.addDocument(id, category, file, title);
    }

    /** Always a download, never rendered by the browser. */
    @GetMapping("/{id}/documents/{documentId}/content")
    @PreAuthorize(Permission.Codes.CASE_VIEW)
    ResponseEntity<byte[]> content(@PathVariable UUID id, @PathVariable UUID documentId) {
        ComplaintRepository.Content content = service.download(id, documentId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(content.mediaType()))
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(content.fileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(content.content());
    }

    @PostMapping("/{id}/archive-decision")
    @PreAuthorize(Permission.Codes.CASE_EDIT)
    ComplaintRequests.Detail archive(@PathVariable UUID id, @Valid @RequestBody ComplaintRequests.ArchiveDecision request) {
        return service.archive(id, request);
    }

    @PostMapping("/{id}/grievance-decision")
    @PreAuthorize(Permission.Codes.CASE_EDIT)
    ComplaintRequests.Detail grievance(@PathVariable UUID id, @Valid @RequestBody ComplaintRequests.GrievanceDecision request) {
        return service.grievance(id, request);
    }

    @PostMapping("/{id}/close")
    @PreAuthorize(Permission.Codes.CASE_EDIT)
    ComplaintRequests.Detail close(@PathVariable UUID id, @Valid @RequestBody ComplaintRequests.Close request) {
        return service.close(id, request.version());
    }

    @PutMapping("/{id}/referral-draft")
    @PreAuthorize(Permission.Codes.CASE_EDIT)
    ComplaintRequests.Detail referral(@PathVariable UUID id, @Valid @RequestBody ComplaintRequests.Referral request) {
        return service.referral(id, request);
    }
}
