package com.lawdesk.documents;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.lawdesk.api.NotFoundException;
import com.lawdesk.security.AdminOverride;
import com.lawdesk.security.CurrentActor;
import com.lawdesk.security.Permission;

/**
 * LD-073: the document that supports a change request stays available to the system administrator who decides it, even when
 * it was hidden afterwards. The download is a read under administrator mode, so the audit trail records it like any other.
 */
@RestController
class SupportingDocumentController {

    private final DocumentService documents;
    private final JdbcClient jdbc;
    private final CurrentActor currentActor;

    SupportingDocumentController(DocumentService documents, JdbcClient jdbc, CurrentActor currentActor) {
        this.documents = documents;
        this.jdbc = jdbc;
        this.currentActor = currentActor;
    }

    @GetMapping("/api/v1/change-requests/{id}/supporting-document")
    @PreAuthorize(Permission.Codes.ROLE_MANAGE)
    ResponseEntity<byte[]> content(@PathVariable UUID id) {
        UUID document = jdbc.sql("select supporting_document_id from change_request where id = :id").param("id", id)
                .query(UUID.class).optional().orElseThrow(() -> new NotFoundException("supporting document"));
        DocumentService.Download download = AdminOverride.run(currentActor.require().id(), null, () -> documents.downloadSupporting(document));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(download.version().mediaType()))
                .contentLength(download.content().length)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(download.version().fileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(download.content());
    }
}
