package com.lawdesk.courts;

import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.lawdesk.api.PageResponse;
import com.lawdesk.security.Permission;

/** Read access to the judicial circuits of the courts. Circuits are changed only by the import. */
@RestController
@RequestMapping("/api/v1/circuits")
class CircuitController {

    private final CircuitQueryService service;

    CircuitController(CircuitQueryService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(Permission.Codes.COURT_VIEW)
    PageResponse<CircuitQueryService.CircuitView> list(@RequestParam(required = false) UUID courtId,
            @RequestParam(required = false) CourtLevel level, @RequestParam(required = false) String type,
            @RequestParam(required = false) String governorate, @RequestParam(required = false) String q,
            @RequestParam(required = false) Boolean active, @RequestParam(required = false) String sourceYear,
            Pageable pageable) {
        return service.search(courtId, level, type, governorate, q, active, sourceYear, pageable);
    }

    @GetMapping("/filters")
    @PreAuthorize(Permission.Codes.COURT_VIEW)
    CircuitQueryService.Filters filters() {
        return service.filters();
    }
}
