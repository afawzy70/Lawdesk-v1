package com.lawdesk.notifications;

import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The port other modules use to raise an in-app notification (requirements section 32, owner decision D11). It writes in
 * the caller's transaction and is idempotent: the same type, record and user is stored once, however often it is raised.
 * Nothing leaves the system.
 */
@Component
public class NotificationPublisher {

    /** Kept for the callers of WP3; the full list is {@link NotificationTypes}. */
    public static final String INFO_REQUEST_OVERDUE = NotificationTypes.INFO_REQUEST_OVERDUE;
    public static final String INFO_REQUEST_ESCALATED = NotificationTypes.INFO_REQUEST_ESCALATED;
    public static final String HEARING_NO_NEXT_DATE = NotificationTypes.HEARING_NO_NEXT_DATE;
    public static final String RISK_HIGH = NotificationTypes.RISK_HIGH;

    private static final Logger log = LoggerFactory.getLogger(NotificationPublisher.class);
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final JdbcClient jdbc;

    NotificationPublisher(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Stores the notification for {@code userId} unless the same one exists or the user switched this kind off.
     *
     * @param recordRef the record it is about as {@code TYPE:id}
     * @param params    values for the text of the type; strings only
     * @return true when a new notification was stored
     */
    public boolean publish(UUID userId, String type, UUID caseId, String recordRef, Map<String, String> params) {
        return publish(userId, type, caseId, recordRef, params, null);
    }

    /**
     * As {@link #publish(UUID, String, UUID, String, Map)} with a {@code token} that is part of the identity: the same
     * record raises a new notification when the token changes (a hearing moved to another day, a task given a new due date).
     */
    public boolean publish(UUID userId, String type, UUID caseId, String recordRef, Map<String, String> params,
            String token) {
        if (userId == null) {
            return false;
        }
        String dedupeKey = type + ":" + recordRef + (token == null ? "" : ":" + token) + ":" + userId;
        return jdbc.sql("""
                        insert into notification (user_id, type, case_id, record_ref, params, dedupe_key)
                        select u.id, :type, :case, :ref, cast(:params as jsonb), :dedupe
                        from app_user u where u.id = :user
                          and not exists (select 1 from notification_preference p
                                          where p.user_id = u.id and p.type = :type and not p.enabled)
                        on conflict (dedupe_key) do nothing""")
                .param("user", userId).param("type", type).param("case", caseId).param("ref", recordRef)
                .param("params", json(params)).param("dedupe", dedupeKey).update() == 1;
    }

    /** One notification to raise with {@link #publishAll}: the same values as {@link #publish(UUID, String, UUID, String, Map, String)}. */
    public record Item(UUID userId, String type, UUID caseId, String recordRef, Map<String, String> params, String token) {
    }

    private static final int CHUNK = 2000;

    /**
     * Raises many notifications with one statement per {@value #CHUNK}, with the rules of {@link #publish}: a user who
     * switched the kind off, a user that does not exist and a notification already stored are skipped. A scan of every case
     * (LD-079) raised thousands, one statement each, and took more than a minute on the data of a real installation.
     *
     * @return the number of notifications newly stored
     */
    public int publishAll(java.util.List<Item> items) {
        int stored = 0;
        java.util.List<Map<String, Object>> chunk = new java.util.ArrayList<>();
        for (Item item : items) {
            if (item.userId() == null) {
                continue;
            }
            Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("user_id", item.userId().toString());
            row.put("type", item.type());
            row.put("case_id", item.caseId() == null ? null : item.caseId().toString());
            row.put("ref", item.recordRef());
            row.put("params", new java.util.TreeMap<>(item.params()));
            row.put("dedupe", item.type() + ":" + item.recordRef() + (item.token() == null ? "" : ":" + item.token()) + ":" + item.userId());
            chunk.add(row);
            if (chunk.size() == CHUNK) {
                stored += store(chunk);
                chunk.clear();
            }
        }
        return chunk.isEmpty() ? stored : stored + store(chunk);
    }

    private int store(java.util.List<Map<String, Object>> rows) {
        try {
            return insert(rows);
        } catch (RuntimeException e) {
            // Never swallowed: the caller's transaction rolls back (nothing half-stored) and the next run raises them again.
            log.error("notification batch of {} failed; the run is rolled back and nothing from it is kept", rows.size(), e);
            throw e;
        }
    }

    private int insert(java.util.List<Map<String, Object>> rows) {
        return jdbc.sql("""
                        insert into notification (user_id, type, case_id, record_ref, params, dedupe_key)
                        select u.id, x.type, x.case_id, x.ref, x.params, x.dedupe
                        from jsonb_to_recordset(cast(:items as jsonb))
                             as x(user_id uuid, type text, case_id uuid, ref text, params jsonb, dedupe text)
                        join app_user u on u.id = x.user_id
                        where not exists (select 1 from notification_preference p
                                          where p.user_id = u.id and p.type = x.type and not p.enabled)
                        on conflict (dedupe_key) do nothing""")
                .param("items", MAPPER.writeValueAsString(rows)).update();
    }

    /**
     * Raises "this adjourned hearing has no next date" for the hearing's responsible member and the case's specialist;
     * when the hearing and the case name nobody, for {@code fallbackUser} (the one who recorded it). Repeats are ignored.
     *
     * @return the number of notifications newly stored
     */
    public int publishHearingWithoutDate(UUID hearingId, UUID fallbackUser) {
        record Row(UUID caseId, UUID responsible, UUID specialist, String reference, String date) {
        }
        Row row = jdbc.sql("""
                        select h.case_id, h.responsible_member_id, c.primary_member_id, c.reference_no, h.hearing_date::text as d
                        from hearing h join legal_case c on c.id = h.case_id where h.id = :id""")
                .param("id", hearingId)
                .query((rs, n) -> new Row(rs.getObject("case_id", UUID.class), rs.getObject("responsible_member_id", UUID.class),
                        rs.getObject("primary_member_id", UUID.class), rs.getString("reference_no"), rs.getString("d")))
                .optional().orElse(null);
        if (row == null) {
            return 0;
        }
        java.util.Set<UUID> users = new java.util.LinkedHashSet<>();
        if (row.responsible() != null) {
            users.add(row.responsible());
        }
        if (row.specialist() != null) {
            users.add(row.specialist());
        }
        if (users.isEmpty() && fallbackUser != null) {
            users.add(fallbackUser);
        }
        int raised = 0;
        for (UUID user : users) {
            if (publish(user, HEARING_NO_NEXT_DATE, row.caseId(), "HEARING:" + hearingId,
                    Map.of("caseReferenceNo", row.reference(), "hearingDate", row.date()))) {
                raised++;
            }
        }
        return raised;
    }

    /** A flat JSON object of strings. */
    static String json(Map<String, String> params) {
        return MAPPER.writeValueAsString(new java.util.TreeMap<>(params));
    }

    static Map<String, String> parse(String json) {
        return MAPPER.readValue(json, new TypeReference<Map<String, String>>() {
        });
    }
}
