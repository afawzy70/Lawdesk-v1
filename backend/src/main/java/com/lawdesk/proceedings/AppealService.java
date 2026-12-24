package com.lawdesk.proceedings;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.api.BusinessRuleException;
import com.lawdesk.api.ConflictException;
import com.lawdesk.api.FieldErrorException;
import com.lawdesk.api.NotFoundException;
import com.lawdesk.audit.AuditLog;
import com.lawdesk.security.ActorRef;
import com.lawdesk.security.CurrentActor;
import com.lawdesk.security.Permission;

/**
 * Appeal decisions and filings of a judgment with a post-judgment record (LD-062). Both are recorded facts: the authority's
 * decision with its approver, and one appeal per litigant with its own proceeding at the next level. Nothing here computes a
 * period or makes a judgment final: a decision not to appeal leaves the opponent's position untouched.
 */
@Service
class AppealService {

    static final String DECISION_RECORDED = "POSTJ_DECISION_RECORDED";
    static final String APPEAL_FILED = "POSTJ_APPEAL_FILED";
    static final String APPEAL_VOIDED = "POSTJ_APPEAL_VOIDED";
    static final String DOCUMENT_ADDED = "POSTJ_APPEAL_DOCUMENT_ADDED";
    static final String DOCUMENT_REMOVED = "POSTJ_APPEAL_DOCUMENT_REMOVED";

    private final PostJudgmentService postJudgments;
    private final PostJudgmentRepository records;
    private final AppealRepository store;
    private final ProceedingService proceedings;
    private final JudicialRecords judicial;
    private final CurrentActor currentActor;
    private final AuditLog audit;

    AppealService(PostJudgmentService postJudgments, PostJudgmentRepository records, AppealRepository store,
            ProceedingService proceedings, JudicialRecords judicial, CurrentActor currentActor, AuditLog audit) {
        this.postJudgments = postJudgments;
        this.records = records;
        this.store = store;
        this.proceedings = proceedings;
        this.judicial = judicial;
        this.currentActor = currentActor;
        this.audit = audit;
    }

    @Transactional
    PostJudgmentRequests.View decide(UUID judgmentId, PostJudgmentRequests.Decision request) {
        ActorRef actor = currentActor.require();
        PostJudgmentService.Context context = postJudgments.registered(judgmentId);
        requireAppealLevel(context);
        String reason = blankToNull(request.reason());
        String approver = blankToNull(request.approverName());
        boolean notAppeal = request.decision() == PostJudgmentRequests.AppealDecision.NOT_APPEAL;
        if (notAppeal && (reason == null || approver == null)) {
            throw new BusinessRuleException(Rules.DECISION_DETAILS_REQUIRED, "a decision not to appeal needs its reason and approver");
        }
        if (request.decidedOn().isBefore(context.judgment().getJudgmentDate())) {
            throw new BusinessRuleException(Rules.DECISION_BEFORE_JUDGMENT, "the decision precedes the judgment");
        }
        if (notAppeal && store.filedKinds(judgmentId).contains("CITRA")) {
            throw new BusinessRuleException(Rules.APPEAL_ALREADY_FILED, "the authority's appeal is already recorded");
        }
        String decision = request.decision().name();
        store.addDecision(judgmentId, decision, reason, approver, request.decidedOn(), actor.id());
        refresh(context, actor);
        record(context, DECISION_RECORDED, "Authority decision on the judgment of %s: %s, decided %s%s".formatted(
                context.judgment().getJudgmentDate(), decision, request.decidedOn(), approver == null ? "" : ", approved by " + approver),
                actor);
        return postJudgments.view(context);
    }

    @Transactional
    PostJudgmentRequests.View file(UUID judgmentId, PostJudgmentRequests.Appeal request) {
        ActorRef actor = currentActor.require();
        // Child before parent (QAD-024): an existing proceeding is locked before the judged one.
        Proceeding existing = request.existingProceedingId() == null ? null
                : judicial.lockedProceeding(request.existingProceedingId());
        PostJudgmentService.Context context = postJudgments.registered(judgmentId);
        String type = requireAppealLevel(context);
        AppealRepository.Litigant litigant = store.litigant(judgmentId, request.litigantId())
                .orElseThrow(() -> new NotFoundException("litigant"));
        boolean authority = "CITRA".equals(litigant.kind());
        if (store.hasLiveAppeal(request.litigantId())) {
            throw new ConflictException("an appeal of this party is already recorded");
        }
        if (authority && store.latestDecision(judgmentId).filter("NOT_APPEAL"::equals).isPresent()) {
            throw new BusinessRuleException(Rules.NON_APPEAL_RECORDED, "the recorded decision is not to appeal");
        }
        UUID proceedingId;
        LocalDate filedOn;
        if (existing != null) {
            if (!existing.getCaseId().equals(context.caseId()) || !context.proceeding().getId().equals(existing.getParentProceedingId())
                    || !existing.getStage().name().equals(type) || store.proceedingTaken(existing.getId())) {
                throw new BusinessRuleException(Rules.NOT_A_LINKABLE_PROCEEDING, "the proceeding cannot carry this appeal");
            }
            proceedingId = existing.getId();
            filedOn = existing.getFilingDate();
        } else {
            // Recording the next level's proceeding is a proceeding write and needs that permission too.
            if (!currentActor.has(Permission.PROCEEDING_MANAGE)) {
                throw new AccessDeniedException("missing PROCEEDING_MANAGE");
            }
            require(request.courtId(), "courtId");
            require(blankToNull(request.courtCaseNumber()), "courtCaseNumber");
            require(request.courtCaseYear(), "courtCaseYear");
            require(request.filedOn(), "filedOn");
            filedOn = request.filedOn();
            proceedingId = proceedings.create(context.caseId(), new ProceedingRequests.Create(Stage.valueOf(type), request.courtId(),
                    request.courtCaseNumber(), request.courtCaseYear(), filedOn, context.proceeding().getId(), request.circuitId(),
                    java.util.List.of(authority ? (type.equals("APPEAL") ? "APPELLANT" : "PETITIONER")
                            : (type.equals("APPEAL") ? "APPELLEE" : "RESPONDENT")))).id();
        }
        String capacity = authority ? "APPELLANT" : "RESPONDENT";
        store.insert(judgmentId, context.caseId(), request.litigantId(), context.proceeding().getId(), type, proceedingId, filedOn,
                capacity, blankToNull(request.note()), actor.id());
        refresh(context, actor);
        record(context, APPEAL_FILED, "%s of %s recorded against the judgment of %s, filed %s".formatted(type, litigant.label(),
                context.judgment().getJudgmentDate(), filedOn), actor);
        return postJudgments.view(context);
    }

    /** A filing recorded by mistake is voided and stays; its proceeding is left for the proceeding screens to correct. */
    @Transactional
    PostJudgmentRequests.View voidAppeal(UUID judgmentId, UUID appealId, PostJudgmentRequests.Void request) {
        ActorRef actor = currentActor.require();
        PostJudgmentService.Context context = postJudgments.registered(judgmentId);
        AppealRepository.Filing filing = store.filing(judgmentId, appealId).orElseThrow(() -> new NotFoundException("appeal"));
        if (store.voidFiling(filing.id(), request.version(), request.reason().strip(), actor.id()) == 0) {
            throw new ConflictException("the appeal was changed by someone else");
        }
        refresh(context, actor);
        record(context, APPEAL_VOIDED, "Appeal record against the judgment of %s voided: %s".formatted(
                context.judgment().getJudgmentDate(), request.reason().strip()), actor);
        return postJudgments.view(context);
    }

    @Transactional
    PostJudgmentRequests.View addDocument(UUID judgmentId, UUID appealId, UUID documentId) {
        ActorRef actor = currentActor.require();
        PostJudgmentService.Context context = postJudgments.registered(judgmentId);
        String title = linkableDocument(context, judgmentId, appealId, documentId);
        if (store.addDocument(appealId, documentId, context.caseId(), actor.id()) == 0) {
            throw new ConflictException("the document is linked to this appeal already");
        }
        record(context, DOCUMENT_ADDED, "Document \"%s\" linked to an appeal".formatted(title), actor);
        return postJudgments.view(context);
    }

    @Transactional
    PostJudgmentRequests.View removeDocument(UUID judgmentId, UUID appealId, UUID documentId) {
        ActorRef actor = currentActor.require();
        PostJudgmentService.Context context = postJudgments.registered(judgmentId);
        String title = linkableDocument(context, judgmentId, appealId, documentId);
        if (store.removeDocument(appealId, documentId) == 0) {
            throw new NotFoundException("link");
        }
        record(context, DOCUMENT_REMOVED, "Document \"%s\" removed from an appeal".formatted(title), actor);
        return postJudgments.view(context);
    }

    private String linkableDocument(PostJudgmentService.Context context, UUID judgmentId, UUID appealId, UUID documentId) {
        if (!currentActor.has(Permission.DOCUMENT_VIEW)) {
            throw new AccessDeniedException("missing DOCUMENT_VIEW");
        }
        store.filing(judgmentId, appealId).filter(f -> "FILED".equals(f.status())).orElseThrow(() -> new NotFoundException("appeal"));
        return store.documentTitle(documentId, context.caseId()).orElseThrow(
                () -> new BusinessRuleException(Rules.DOCUMENT_NOT_IN_CASE, "the document is not a current document of the case"));
    }

    /**
     * Program document sections 2 and 5: while an appeal is recorded the judgment is under appeal or cassation; otherwise it
     * keeps the status its outcome gave. The statuses stay separate from each side's decision.
     */
    private void refresh(PostJudgmentService.Context context, ActorRef actor) {
        UUID judgmentId = context.judgment().getId();
        PostJudgmentRepository.Record before = records.find(judgmentId).orElseThrow();
        List<String> filed = store.filedKinds(judgmentId);
        String status = filed.isEmpty()
                ? PostJudgmentService.initialStatus(context.judgment())
                : ("APPEAL".equals(PostJudgmentService.appealType(context.proceeding().getStage())) ? "UNDER_APPEAL" : "UNDER_CASSATION");
        String decision = filed.contains("CITRA") ? "APPEAL" : store.latestDecision(judgmentId).orElse("UNDECIDED");
        store.applyState(judgmentId, status, decision, filed.isEmpty() ? null : "APPEAL_FILED", actor.id());
        if (!status.equals(before.proceduralStatus())) {
            store.addHistory(judgmentId, before.proceduralStatus(), status, actor.id());
            audit.recordWithChange("POSTJ_STATUS_CHANGE", actor.id(), actor.username(), "JUDGMENT", judgmentId.toString(),
                    before.proceduralStatus() + " -> " + status);
        }
    }

    private void record(PostJudgmentService.Context context, String type, String summary, ActorRef actor) {
        judicial.recordEvent(context.caseId(), type, PostJudgmentService.fit(summary));
        audit.recordWithChange(type, actor.id(), actor.username(), "JUDGMENT", context.judgment().getId().toString(), null);
    }

    private static String requireAppealLevel(PostJudgmentService.Context context) {
        String type = PostJudgmentService.appealType(context.proceeding().getStage());
        if (type == null) {
            throw new BusinessRuleException(Rules.NO_FURTHER_APPEAL_LEVEL, "no appeal level follows " + context.proceeding().getStage());
        }
        return type;
    }

    private static void require(Object value, String field) {
        if (value == null) {
            throw new FieldErrorException(field, "NotNull");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
