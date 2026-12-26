package com.lawdesk.changes;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.lawdesk.api.BusinessRuleException;
import com.lawdesk.api.ConflictException;
import com.lawdesk.api.NotFoundException;
import com.lawdesk.cases.CaseAccessPolicy;
import com.lawdesk.notifications.NotificationPublisher;
import com.lawdesk.notifications.NotificationTypes;
import com.lawdesk.security.ActorRef;
import com.lawdesk.security.AdminOverride;
import com.lawdesk.security.CurrentActor;
import com.lawdesk.security.Permission;

/**
 * The approval cycle of LD-073. A researcher asks to edit, hide or restore a record that was recorded before; the system
 * administrator approves or rejects. An approved request is carried out in the same transaction by the owner of the record,
 * under administrator mode with the request number as the reason, so the audit trail names the request. If the carrying out
 * fails nothing is approved: the request stays open with the failure written on it.
 */
@Service
public class ChangeRequestService {

    static final String NOT_ALLOWED = "CHANGE_REQUEST_NOT_ALLOWED";
    static final String NOT_OPEN = "CHANGE_REQUEST_NOT_OPEN";
    static final String NOTHING_TO_CHANGE = "CHANGE_NOTHING_TO_CHANGE";
    static final String TARGET_CHANGED = "CHANGE_TARGET_CHANGED";
    static final String NOT_APPLIED = "CHANGE_NOT_APPLIED";
    static final String OWN_REQUEST = "CHANGE_OWN_REQUEST";

    private final ChangeRequestStore store;
    private final Map<String, ChangeTarget> targets;
    private final CurrentActor currentActor;
    private final CaseAccessPolicy access;
    private final NotificationPublisher notifications;
    private final TransactionTemplate tx;

    ChangeRequestService(ChangeRequestStore store, List<ChangeTarget> targets, CurrentActor currentActor, CaseAccessPolicy access,
            NotificationPublisher notifications, PlatformTransactionManager transactions) {
        this.store = store;
        this.targets = targets.stream().collect(Collectors.toMap(ChangeTarget::type, Function.identity()));
        this.currentActor = currentActor;
        this.access = access;
        this.notifications = notifications;
        this.tx = new TransactionTemplate(transactions);
    }

    private ChangeTarget target(String type) {
        ChangeTarget target = targets.get(type);
        if (target == null) {
            throw new BusinessRuleException(NOT_ALLOWED, "this kind of record is not part of the approval cycle");
        }
        return target;
    }

    // ---- asking and withdrawing -------------------------------------------------------------------------------------------

    public ChangeRequests.View submit(ChangeRequests.Submit s) {
        ActorRef actor = currentActor.require();
        access.requireView(s.caseId());
        if (!store.mayRequest(actor.id(), s.caseId())) {
            throw new AccessDeniedException("only the responsible researcher and the supervisor may ask for a change");
        }
        ChangeTarget target = target(s.targetType());
        if (!target.exists(s.targetId(), s.caseId())) {
            throw new NotFoundException("record");
        }
        if (!target.kinds().contains(s.kind())) {
            throw new BusinessRuleException(NOT_ALLOWED, "this kind of change is not part of the approval cycle for this record");
        }
        boolean hidden = target.hidden(s.targetId(), s.caseId());
        if (s.kind() == ChangeKind.RESTORE ? !hidden : hidden) {
            throw new BusinessRuleException(NOT_ALLOWED, hidden ? "the record is hidden" : "the record is not hidden");
        }
        List<ChangeRequests.Change> changes = null;
        if (s.kind() == ChangeKind.EDIT) {
            changes = proposals(target, s);
        } else if (s.changes() != null && !s.changes().isEmpty()) {
            throw new BusinessRuleException(NOT_ALLOWED, "only an edit names fields");
        }
        if (s.supportingDocumentId() != null && !store.documentOfCase(s.supportingDocumentId(), s.caseId())) {
            throw new NotFoundException("supporting document");
        }
        long version = target.versionOf(s.targetId(), s.caseId());
        List<ChangeRequests.Change> stored = changes;
        UUID id;
        try {
            id = tx.execute(status -> {
                UUID created = store.insert(s, version, stored, actor.id());
                store.event(created, "SUBMITTED", actor.id(), null);
                return created;
            });
        } catch (DuplicateKeyException e) {
            throw new BusinessRuleException("CHANGE_REQUEST_ALREADY_OPEN", "an open request already exists for this record");
        }
        ChangeRequestStore.Row row = store.find(id).orElseThrow();
        for (UUID administrator : store.administrators()) {
            if (!administrator.equals(actor.id())) {
                notifications.publish(administrator, NotificationTypes.CHANGE_REQUEST_NEW, row.caseId(), "CHANGE:" + id,
                        Map.of("number", String.valueOf(row.number()), "caseReferenceNo", row.caseReferenceNo()));
            }
        }
        return view(row, target);
    }

    /** The proposals checked against the white list, the current values and the owner's own checks. */
    private List<ChangeRequests.Change> proposals(ChangeTarget target, ChangeRequests.Submit s) {
        if (s.changes() == null || s.changes().isEmpty()) {
            throw new BusinessRuleException(NOT_ALLOWED, "name the fields to change");
        }
        Map<String, String> proposed = new LinkedHashMap<>();
        for (ChangeRequests.Proposal p : s.changes()) {
            if (!target.editableFields().contains(p.field())) {
                throw new BusinessRuleException(NOT_ALLOWED, "the field " + p.field() + " cannot be changed by a request");
            }
            if (proposed.put(p.field(), p.proposed().strip()) != null) {
                throw new BusinessRuleException(NOT_ALLOWED, "a field is named once");
            }
        }
        Map<String, String> current = target.current(s.targetId(), s.caseId(), new LinkedHashSet<>(proposed.keySet()));
        List<ChangeRequests.Change> changes = new ArrayList<>();
        for (Map.Entry<String, String> e : proposed.entrySet()) {
            String now = current.getOrDefault(e.getKey(), "");
            if (!now.equals(e.getValue())) {
                changes.add(new ChangeRequests.Change(e.getKey(), now, e.getValue(), target.label(e.getKey(), now), target.label(e.getKey(), e.getValue())));
            }
        }
        if (changes.isEmpty()) {
            throw new BusinessRuleException(NOTHING_TO_CHANGE, "the proposed values are the current ones");
        }
        Map<String, String> real = new LinkedHashMap<>();
        changes.forEach(c -> real.put(c.field(), c.proposed()));
        target.check(s.targetId(), s.caseId(), real);
        return changes;
    }

    public void withdraw(UUID id) {
        ActorRef actor = currentActor.require();
        tx.executeWithoutResult(status -> {
            ChangeRequestStore.Row row = store.lock(id).orElseThrow(() -> new NotFoundException("change request"));
            if (!row.requestedBy().equals(actor.id())) {
                throw new NotFoundException("change request");
            }
            if (!row.status().equals("PENDING")) {
                throw new ConflictException("the request was already decided");
            }
            store.decide(id, "WITHDRAWN", actor.id(), null);
            store.event(id, "WITHDRAWN", actor.id(), null);
        });
    }

    // ---- the administrator's decision ---------------------------------------------------------------------------------------

    public ChangeRequests.View approve(UUID id, boolean acknowledgeConflict) {
        ActorRef actor = currentActor.require();
        ChangeRequestStore.Row before = store.find(id).orElseThrow(() -> new NotFoundException("change request"));
        String why = ("Change request #" + before.number() + ": " + before.reason());
        why = why.length() > 500 ? why.substring(0, 500) : why;
        try {
            AdminOverride.run(actor.id(), why, () -> tx.execute(status -> carryOut(id, actor, acknowledgeConflict)));
        } catch (BusinessRuleException | ConflictException | AccessDeniedException | NotFoundException e) {
            if (e instanceof BusinessRuleException b && (NOT_OPEN.equals(b.rule()) || OWN_REQUEST.equals(b.rule()) || TARGET_CHANGED.equals(b.rule()))) {
                throw e;
            }
            failed(id, actor, e);
            throw new BusinessRuleException(NOT_APPLIED, "the change could not be carried out; the request stays open: " + e.getMessage());
        } catch (RuntimeException e) {
            failed(id, actor, e);
            throw new BusinessRuleException(NOT_APPLIED, "the change could not be carried out; the request stays open");
        }
        ChangeRequestStore.Row done = store.find(id).orElseThrow();
        notifications.publish(done.requestedBy(), NotificationTypes.CHANGE_REQUEST_APPROVED, done.caseId(), "CHANGE:" + id,
                Map.of("number", String.valueOf(done.number()), "caseReferenceNo", done.caseReferenceNo()));
        return view(done, target(done.targetType()));
    }

    private Object carryOut(UUID id, ActorRef actor, boolean acknowledgeConflict) {
        ChangeRequestStore.Row row = store.lock(id).orElseThrow(() -> new NotFoundException("change request"));
        if (!row.status().equals("PENDING")) {
            throw new BusinessRuleException(NOT_OPEN, "the request was already decided");
        }
        if (row.requestedBy().equals(actor.id())) {
            throw new BusinessRuleException(OWN_REQUEST, "a request is not approved by the one who made it");
        }
        ChangeTarget target = target(row.targetType());
        if (target.versionOf(row.targetId(), row.caseId()) != row.targetVersion() && !acknowledgeConflict) {
            store.event(id, "CONFLICT_SEEN", actor.id(), "the record changed after the request was written");
            throw new BusinessRuleException(TARGET_CHANGED, "the record changed after the request was written");
        }
        store.decide(id, "APPROVED", actor.id(), null);
        store.event(id, "APPROVED", actor.id(), null);
        Map<String, String> proposed = new LinkedHashMap<>();
        if (row.changes() != null) {
            row.changes().forEach(c -> proposed.put(c.field(), c.proposed()));
        }
        target.apply(row.kind(), row.targetId(), row.caseId(), proposed, "Change request #" + row.number() + ": " + row.reason());
        store.applied(id);
        store.event(id, "APPLIED", actor.id(), null);
        return null;
    }

    /** The failure is written after the transaction that failed was rolled back: the request is still open. */
    private void failed(UUID id, ActorRef actor, RuntimeException e) {
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        tx.executeWithoutResult(status -> {
            store.failed(id, message);
            store.event(id, "APPLY_FAILED", actor.id(), message);
        });
    }

    public ChangeRequests.View reject(UUID id, String reason) {
        ActorRef actor = currentActor.require();
        tx.executeWithoutResult(status -> {
            ChangeRequestStore.Row row = store.lock(id).orElseThrow(() -> new NotFoundException("change request"));
            if (!row.status().equals("PENDING")) {
                throw new BusinessRuleException(NOT_OPEN, "the request was already decided");
            }
            if (row.requestedBy().equals(actor.id())) {
                throw new BusinessRuleException(OWN_REQUEST, "a request is not decided by the one who made it");
            }
            store.decide(id, "REJECTED", actor.id(), reason.strip());
            store.event(id, "REJECTED", actor.id(), reason.strip());
        });
        ChangeRequestStore.Row done = store.find(id).orElseThrow();
        notifications.publish(done.requestedBy(), NotificationTypes.CHANGE_REQUEST_REJECTED, done.caseId(), "CHANGE:" + id,
                Map.of("number", String.valueOf(done.number()), "caseReferenceNo", done.caseReferenceNo(), "reason", reason.strip()));
        return view(done, target(done.targetType()));
    }

    // ---- reading ----------------------------------------------------------------------------------------------------------------

    private boolean administrator() {
        return currentActor.has(Permission.ROLE_MANAGE);
    }

    public ChangeRequests.View get(UUID id) {
        ChangeRequestStore.Row row = store.find(id).orElseThrow(() -> new NotFoundException("change request"));
        if (!administrator() && !row.requestedBy().equals(currentActor.require().id())) {
            throw new NotFoundException("change request");
        }
        return view(row, target(row.targetType()));
    }

    public com.lawdesk.api.PageResponse<ChangeRequests.View> list(String status, UUID caseId, boolean mine, int page, int size) {
        ActorRef actor = currentActor.require();
        UUID requester = mine || !administrator() ? actor.id() : null;
        int limit = Math.max(1, Math.min(size, 100));
        List<ChangeRequests.View> items = store.list(status, requester, caseId, limit, Math.max(0, page) * limit).stream()
                .map(r -> view(r, target(r.targetType()))).toList();
        long total = store.count(status, requester, caseId);
        return new com.lawdesk.api.PageResponse<>(items, Math.max(0, page), limit, total, (int) ((total + limit - 1) / limit));
    }

    public com.lawdesk.api.PageResponse<ChangeRequests.Event> events(int page, int size) {
        int limit = Math.max(1, Math.min(size, 100));
        long total = store.eventCount();
        return new com.lawdesk.api.PageResponse<>(store.events(limit, Math.max(0, page) * limit), Math.max(0, page), limit, total,
                (int) ((total + limit - 1) / limit));
    }

    /** True when the signed-in user may ask for a change on the case (the case itself must be visible to them). */
    public boolean mayRequest(UUID caseId) {
        access.requireView(caseId);
        return store.mayRequest(currentActor.require().id(), caseId);
    }

    /** What the case record shows for hidden records: that something is hidden, never what. */
    public List<ChangeRequests.HiddenItem> hiddenIn(UUID caseId) {
        access.requireView(caseId);
        boolean may = store.mayRequest(currentActor.require().id(), caseId);
        List<ChangeRequests.HiddenItem> items = new ArrayList<>();
        for (ChangeTarget target : targets.values()) {
            if (!target.kinds().contains(ChangeKind.RESTORE)) {
                continue;
            }
            for (ChangeTarget.Hidden h : target.hiddenIn(caseId)) {
                UUID open = store.openRequest(target.type(), h.id(), caseId).orElse(null);
                items.add(new ChangeRequests.HiddenItem(target.type(), h.id(), h.at(), open, may && open == null));
            }
        }
        items.sort((a, b) -> b.hiddenAt().compareTo(a.hiddenAt()));
        return items;
    }

    private ChangeRequests.View view(ChangeRequestStore.Row r, ChangeTarget target) {
        boolean changed = r.status().equals("PENDING") && target.exists(r.targetId(), r.caseId())
                && target.versionOf(r.targetId(), r.caseId()) != r.targetVersion();
        return new ChangeRequests.View(r.id(), r.number(), r.kind(), r.targetType(), r.targetId(), r.caseId(), r.caseReferenceNo(),
                r.changes(), r.reason(), r.supportingDocumentId(), r.status(), r.requestedBy(), r.requestedByName(), r.requestedAt(),
                r.decidedBy(), r.decidedAt(), r.decisionReason(), r.appliedAt(), r.lastApplyError(), changed);
    }

}
