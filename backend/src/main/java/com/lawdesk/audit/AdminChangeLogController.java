package com.lawdesk.audit;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;
import com.lawdesk.security.Permission;

/**
 * {@code GET /api/v1/admin/change-log}: what administrators changed outside the ordinary rules (LD-076), newest first: the
 * row before and after, the user, the time and the reason. Read-only; nobody can change or remove an entry.
 */
@RestController
class AdminChangeLogController {

    record Entry(long id, Instant occurredAt, UUID actorId, String actorName, String reason, String table, UUID rowId,
            UUID caseId, String operation, JsonNode before, JsonNode after) {
    }

    private final JdbcClient jdbc;
    private final tools.jackson.databind.ObjectMapper json;

    AdminChangeLogController(JdbcClient jdbc, tools.jackson.databind.ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @GetMapping("/api/v1/admin/change-log")
    @PreAuthorize(Permission.Codes.ROLE_MANAGE)
    List<Entry> list(@RequestParam(required = false) UUID caseId, @RequestParam(defaultValue = "100") int size) {
        int limit = Math.max(1, Math.min(size, 500));
        return jdbc.sql("""
                select l.id, l.occurred_at, l.actor_id, coalesce(u.display_name, u.username) as actor_name, l.reason,
                       l.table_name, l.row_id, l.case_id, l.operation, l.old_row::text as old_row, l.new_row::text as new_row
                from admin_change_log l left join app_user u on u.id = l.actor_id
                where (cast(:caseId as uuid) is null or l.case_id = cast(:caseId as uuid))
                order by l.occurred_at desc, l.id desc limit :limit""")
                .param("caseId", caseId, java.sql.Types.OTHER).param("limit", limit)
                .query((rs, n) -> new Entry(rs.getLong("id"), rs.getTimestamp("occurred_at").toInstant(),
                        rs.getObject("actor_id", UUID.class), rs.getString("actor_name"), rs.getString("reason"),
                        rs.getString("table_name"), rs.getObject("row_id", UUID.class), rs.getObject("case_id", UUID.class),
                        rs.getString("operation"), parse(rs.getString("old_row")), parse(rs.getString("new_row"))))
                .list();
    }

    private JsonNode parse(String text) {
        if (text == null) {
            return null;
        }
        try {
            return json.readTree(text);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
