package com.lawdesk.changes;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.lawdesk.api.BusinessRuleException;
import com.lawdesk.api.NotFoundException;
import com.lawdesk.audit.AuditLog;
import com.lawdesk.security.ActorRef;
import com.lawdesk.security.CurrentActor;
import com.lawdesk.security.Permission;

/** LD-073: the system administrator names the direct supervisor of a user, who asks for changes on that user's cases. */
@RestController
@RequestMapping("/api/v1/users")
class DirectSupervisorController {

    static final String NOT_OWN_SUPERVISOR = "SUPERVISOR_IS_SELF";
    static final String SUPERVISOR_UNKNOWN = "SUPERVISOR_UNKNOWN";

    record Body(UUID supervisorId) {
    }

    private final JdbcClient jdbc;
    private final CurrentActor currentActor;
    private final AuditLog audit;

    DirectSupervisorController(JdbcClient jdbc, CurrentActor currentActor, AuditLog audit) {
        this.jdbc = jdbc;
        this.currentActor = currentActor;
        this.audit = audit;
    }

    /** {@code supervisorId} null leaves the user without one: the head of the section takes the role. */
    @PutMapping("/{userId}/direct-supervisor")
    @PreAuthorize(Permission.Codes.ROLE_MANAGE)
    @Transactional
    ResponseEntity<Void> set(@PathVariable UUID userId, @RequestBody Body body) {
        ActorRef actor = currentActor.require();
        if (userId.equals(body.supervisorId())) {
            throw new BusinessRuleException(NOT_OWN_SUPERVISOR, "a user is not their own supervisor");
        }
        if (body.supervisorId() != null && !jdbc.sql("select exists (select 1 from app_user where id = :s and enabled)")
                .param("s", body.supervisorId()).query(Boolean.class).single()) {
            throw new BusinessRuleException(SUPERVISOR_UNKNOWN, "the supervisor is not an active user");
        }
        if (jdbc.sql("update app_user set direct_supervisor_id = :s where id = :u").param("s", body.supervisorId()).param("u", userId)
                .update() == 0) {
            throw new NotFoundException("user");
        }
        audit.recordWithChange("USER_SUPERVISOR_CHANGE", actor.id(), actor.username(), "USER", userId.toString(),
                body.supervisorId() == null ? "none" : "supervisor=" + body.supervisorId());
        return ResponseEntity.noContent().build();
    }
}
