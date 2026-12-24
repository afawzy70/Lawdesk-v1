package com.lawdesk.cases;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.api.BusinessRuleException;
import com.lawdesk.api.ConflictException;
import com.lawdesk.api.FieldErrorException;
import com.lawdesk.api.NotFoundException;
import com.lawdesk.audit.AuditLog;
import com.lawdesk.security.ActorRef;
import com.lawdesk.security.AdminOverride;
import com.lawdesk.security.CurrentActor;
import com.lawdesk.security.Permission;

/**
 * The status of a case along the approved transitions (LD-076). A change keeps the previous and the new status, the date,
 * the user, the next session and the notes in {@code case_status_history}; a status of waiting records who must act and by
 * when. Only an administrator may leave the approved transitions, and only with a reason.
 */
@Service
class LitigationStatusService {

    static final String UNCHANGED = "STATUS_UNCHANGED";

    private final CaseRepository cases;
    private final CaseTimeline timeline;
    private final CurrentActor currentActor;
    private final CaseAccessPolicy access;
    private final AuditLog audit;
    private final JdbcClient jdbc;
    private final CaseClosingCheck closing;

    LitigationStatusService(CaseRepository cases, CaseTimeline timeline, CurrentActor currentActor,
            CaseAccessPolicy access, AuditLog audit, JdbcClient jdbc, CaseClosingCheck closing) {
        this.cases = cases;
        this.timeline = timeline;
        this.currentActor = currentActor;
        this.access = access;
        this.audit = audit;
        this.jdbc = jdbc;
        this.closing = closing;
    }

    List<LitigationStatusRequests.Reference> reference() {
        return Arrays.stream(LitigationStatus.values()).map(LitigationStatusRequests.Reference::of).toList();
    }

    @Transactional
    LegalCase change(UUID id, LitigationStatusRequests.Change request) {
        ActorRef actor = currentActor.require();
        access.requireView(id);
        LegalCase current = cases.find(id).orElseThrow(() -> new NotFoundException("case"));
        access.requireDistribute(id, Permission.CASE_STATUS_CHANGE);
        if (!AdminOverride.active() && current.status() == CaseStatus.ARCHIVED) {
            throw new BusinessRuleException(CaseService.CASE_READ_ONLY, "case " + id + " is archived");
        }
        if (current.version() != request.version()) {
            throw new ConflictException("case " + id + " has changed since version " + request.version());
        }
        LitigationStatus to = LitigationStatus.valueOf(request.status());
        String stored = current.details().litigationStatus();
        LitigationStatus from = stored == null ? null : LitigationStatus.valueOf(stored);
        if (from == to) {
            throw new BusinessRuleException(UNCHANGED, "the case is already " + to);
        }
        boolean override = false;
        boolean administrator = AdminOverride.active();
        if (from != null && !from.canChangeTo(to)) {
            if (administrator) {
                override = true;
            } else if (request.overrideReason() == null || !currentActor.has(Permission.ROLE_MANAGE)) {
                if (request.overrideReason() != null) {
                    throw new AccessDeniedException("only an administrator may leave the approved transitions");
                }
                throw new BusinessRuleException(CaseService.STATUS_TRANSITION_NOT_ALLOWED, from + " -> " + to);
            }
            override = true;
        } else if (request.overrideReason() != null && !administrator) {
            throw new FieldErrorException("overrideReason", "Null");
        }
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        if (to.needsNextHearing()) {
            if (request.nextHearingOn() == null) {
                throw new FieldErrorException("nextHearingOn", "NotNull");
            }
            if (request.nextHearingOn().isBefore(today)) {
                throw new FieldErrorException("nextHearingOn", "FutureOrPresent");
            }
        }
        if (to.isWaiting()) {
            if (request.waitingParty() == null) {
                throw new FieldErrorException("waitingParty", "NotBlank");
            }
            if (request.waitingUntil() == null) {
                throw new FieldErrorException("waitingUntil", "NotNull");
            }
            if (request.waitingUntil().isBefore(today)) {
                throw new FieldErrorException("waitingUntil", "FutureOrPresent");
            }
        }
        // The lifecycle status follows the status (owner decision). Ending a case still passes the closing check, and
        // reopening a closed one still needs a reason, exactly as when the lifecycle status was changed by hand.
        CaseStatus lifecycle = to.lifecycle();
        boolean ends = lifecycle == CaseStatus.CLOSED || lifecycle == CaseStatus.ARCHIVED;
        String acknowledged = "";
        if (!administrator && ends && current.status() != lifecycle) {
            CaseClosingCheck.Result open = closing.of(id);
            if (open.hasWarnings()) {
                if (!Boolean.TRUE.equals(request.acknowledgeOpenItems())) {
                    throw new BusinessRuleException(CaseService.CLOSING_OPEN_ITEMS, "the case still has open items: "
                            + open.findings().stream().map(CaseClosingCheck.Finding::code).toList());
                }
                acknowledged = " [open items acknowledged: " + String.join(", ",
                        open.findings().stream().map(f -> f.code() + "=" + f.count()).toList()) + "]";
            }
        }
        if (!administrator && current.status() == CaseStatus.CLOSED && !ends && request.note() == null) {
            throw new BusinessRuleException(CaseService.REASON_REQUIRED, "reopening a closed case needs a reason");
        }
        LegalCase changed = cases.changeLitigationStatus(id, request.version(), stored, to.name(), lifecycle, actor.id())
                .orElseThrow(() -> new ConflictException("case " + id + " has changed concurrently"));
        jdbc.sql("""
                insert into case_status_history (case_id, from_status, to_status, changed_by, next_hearing_on,
                                                 waiting_party, waiting_until, note, override_reason)
                values (:case, :from, :to, :by, :hearing, :party, :until, :note, :override)""")
                .param("case", id).param("from", stored).param("to", to.name()).param("by", actor.id())
                .param("hearing", to.needsNextHearing() ? request.nextHearingOn() : null)
                .param("party", to.isWaiting() ? request.waitingParty() : null)
                .param("until", to.isWaiting() ? request.waitingUntil() : null)
                .param("note", request.note()).param("override", override ? overrideText(request) : null).update();
        timeline.append(id, CaseTimeline.CASE_LITIGATION_STATUS_CHANGED,
                CaseTimeline.fit((from == null ? "—" : from.name()) + " -> " + to.name()
                        + (override ? " [administrator override: " + overrideText(request) + "]" : "")), actor.id());
        if (current.status() != lifecycle) {
            timeline.append(id, CaseTimeline.CASE_STATUS_CHANGED, CaseTimeline.fit(current.status() + " -> " + lifecycle
                    + " (follows the case status)" + acknowledged), actor.id());
        }
        if (override) {
            audit.recordWithChange("CASE_STATUS_OVERRIDE", actor.id(), actor.username(), "CASE", id.toString(),
                    (from == null ? "-" : from.name()) + "->" + to.name());
        }
        return changed;
    }

    /** The reason an administrator gave for leaving the approved transitions: in the request, or the reason of the override. */
    private static String overrideText(LitigationStatusRequests.Change request) {
        if (request.overrideReason() != null) {
            return request.overrideReason();
        }
        AdminOverride.Active active = AdminOverride.current();
        return active == null || active.reason() == null ? "administrator override" : active.reason();
    }

    @Transactional(readOnly = true)
    List<LitigationStatusRequests.Entry> history(UUID id) {
        access.requireView(id);
        cases.find(id).orElseThrow(() -> new NotFoundException("case"));
        return jdbc.sql("""
                select h.id, h.case_id, h.from_status, h.to_status, h.changed_at, h.changed_by,
                       coalesce(u.display_name, u.username) as changed_by_name, h.next_hearing_on, h.waiting_party,
                       h.waiting_until, h.note, h.override_reason
                from case_status_history h left join app_user u on u.id = h.changed_by
                where h.case_id = :case order by h.changed_at desc, h.id""")
                .param("case", id)
                .query((rs, n) -> new LitigationStatusRequests.Entry(rs.getObject("id", UUID.class),
                        rs.getObject("case_id", UUID.class), rs.getString("from_status"), rs.getString("to_status"),
                        rs.getTimestamp("changed_at").toInstant(), rs.getObject("changed_by", UUID.class),
                        rs.getString("changed_by_name"),
                        rs.getObject("next_hearing_on", LocalDate.class), rs.getString("waiting_party"),
                        rs.getObject("waiting_until", LocalDate.class), rs.getString("note"),
                        rs.getString("override_reason")))
                .list();
    }
}
