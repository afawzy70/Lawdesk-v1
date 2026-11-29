package com.lawdesk.deadlines;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.api.ConflictException;
import com.lawdesk.api.FieldErrorException;
import com.lawdesk.api.NotFoundException;
import com.lawdesk.audit.AuditLog;
import com.lawdesk.security.ActorRef;
import com.lawdesk.security.CurrentActor;

/** Writes of the appeal-deadline settings entries (LD-063). Every save adds a version row and an audit event. */
@Service
class AppealSettingsService {

    private final JdbcClient jdbc;
    private final CurrentActor currentActor;
    private final AuditLog audit;

    AppealSettingsService(JdbcClient jdbc, CurrentActor currentActor, AuditLog audit) {
        this.jdbc = jdbc;
        this.currentActor = currentActor;
        this.audit = audit;
    }

    /**
     * Program document section 4.1: the screen is for the system administrator or the legal affairs manager. The deadline
     * permissions are also held by other roles, so the role itself is required on top of them.
     */
    private ActorRef requireSettingsRole() {
        ActorRef actor = currentActor.require();
        boolean allowed = jdbc.sql("""
                        select exists (select 1 from user_role ur join app_role r on r.id = ur.role_id
                                       where ur.user_id = :user and r.code in ('ADMIN', 'LEGAL_MANAGER'))""")
                .param("user", actor.id()).query(Boolean.class).single();
        if (!allowed) {
            throw new AccessDeniedException("the appeal-deadline settings are for the administrator or the legal affairs manager");
        }
        return actor;
    }

    @Transactional(readOnly = true)
    List<AppealSettingsController.Entry> list() {
        requireSettingsRole();
        return jdbc.sql("select * from appeal_deadline_setting order by judgment_level, appeal_type, claim_type, effective_from, id")
                .query((rs, n) -> AppealSettingsController.entry(rs)).list();
    }

    @Transactional(readOnly = true)
    List<AppealSettingsController.Version> versions(UUID id) {
        requireSettingsRole();
        find(id);
        return jdbc.sql("""
                        select v.*, u.display_name from appeal_deadline_setting_version v left join app_user u on u.id = v.changed_by
                        where v.setting_id = :id order by v.version""")
                .param("id", id).query((rs, n) -> AppealSettingsController.version(rs)).list();
    }

    @Transactional
    AppealSettingsController.Entry create(AppealSettingsController.Input input) {
        ActorRef actor = requireSettingsRole();
        check(input);
        UUID id = bind(jdbc.sql("""
                insert into appeal_deadline_setting (judgment_level, appeal_type, claim_type, period_days, start_basis, legal_reference,
                                                     effective_from, effective_to, status, created_by, updated_by)
                values (:level, :type, :claim, :days, :basis, :reference, :from, :to, :status, :actor, :actor) returning id"""),
                input, actor).query(UUID.class).single();
        return saved(id, actor, "APPEAL_SETTING_CREATE");
    }

    @Transactional
    AppealSettingsController.Entry update(UUID id, AppealSettingsController.Input input) {
        ActorRef actor = requireSettingsRole();
        check(input);
        find(id);
        if (input.version() == null || bind(jdbc.sql("""
                update appeal_deadline_setting set judgment_level = :level, appeal_type = :type, claim_type = :claim, period_days = :days,
                       start_basis = :basis, legal_reference = :reference, effective_from = :from, effective_to = :to, status = :status,
                       version = version + 1, updated_at = now(), updated_by = :actor
                where id = :id and version = :version"""), input, actor).param("id", id).param("version", input.version()).update() == 0) {
            throw new ConflictException("the entry was changed by someone else");
        }
        return saved(id, actor, "APPEAL_SETTING_UPDATE");
    }

    private AppealSettingsController.Entry saved(UUID id, ActorRef actor, String action) {
        jdbc.sql("""
                        insert into appeal_deadline_setting_version (setting_id, version, judgment_level, appeal_type, claim_type,
                               period_days, start_basis, legal_reference, effective_from, effective_to, status, changed_by)
                        select id, version, judgment_level, appeal_type, claim_type, period_days, start_basis, legal_reference,
                               effective_from, effective_to, status, :actor from appeal_deadline_setting where id = :id""")
                .param("actor", actor.id()).param("id", id).update();
        audit.recordWithChange(action, actor.id(), actor.username(), "APPEAL_DEADLINE_SETTING", id.toString(), null);
        return find(id);
    }

    private AppealSettingsController.Entry find(UUID id) {
        return jdbc.sql("select * from appeal_deadline_setting where id = :id").param("id", id)
                .query((rs, n) -> AppealSettingsController.entry(rs)).optional().orElseThrow(() -> new NotFoundException("setting"));
    }

    private static void check(AppealSettingsController.Input input) {
        if (input.effectiveTo() != null && !input.effectiveTo().isAfter(input.effectiveFrom())) {
            throw new FieldErrorException("effectiveTo", "AfterEffectiveFrom");
        }
    }

    private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec spec, AppealSettingsController.Input input, ActorRef actor) {
        return spec.param("level", input.judgmentLevel().name()).param("type", input.appealType().name())
                .param("claim", input.claimType().name()).param("days", input.periodDays()).param("basis", input.startBasis().name())
                .param("reference", input.legalReference().strip()).param("from", input.effectiveFrom()).param("to", input.effectiveTo())
                .param("status", input.status().name()).param("actor", actor.id());
    }
}
