package com.lawdesk.courts;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.lawdesk.api.FieldErrorException;
import com.lawdesk.security.CurrentActor;
import com.lawdesk.security.Permission;

/**
 * Court and circuit dataset import. {@code dryRun} defaults to true: nothing is written to courts or circuits unless the
 * caller sends {@code dryRun=false} together with the id of a dry run of the same file.
 */
@RestController
@RequestMapping("/api/v1/court-circuit-imports")
class CircuitImportController {

    private final CircuitImportService service;
    private final CurrentActor currentActor;

    CircuitImportController(CircuitImportService service, CurrentActor currentActor) {
        this.service = service;
        this.currentActor = currentActor;
    }

    @PostMapping(consumes = "multipart/form-data")
    @PreAuthorize(Permission.Codes.COURT_MANAGE)
    CircuitImportService.Report run(@RequestParam("file") MultipartFile file, @RequestParam String sourceYear,
            @RequestParam(defaultValue = "true") boolean dryRun, @RequestParam(required = false) UUID dryRunId,
            @RequestParam(required = false) String mapping) throws IOException {
        if (file.getSize() > CircuitImportService.MAX_BYTES) {
            throw new FieldErrorException("file", "Size");
        }
        return service.run(file.getBytes(), file.getOriginalFilename(), sourceYear, dryRun, dryRunId, mapping,
                currentActor.require());
    }

    @GetMapping
    @PreAuthorize(Permission.Codes.COURT_MANAGE)
    List<CircuitImportService.Report> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    @PreAuthorize(Permission.Codes.COURT_MANAGE)
    CircuitImportService.Report get(@PathVariable UUID id) {
        return service.get(id);
    }
}
