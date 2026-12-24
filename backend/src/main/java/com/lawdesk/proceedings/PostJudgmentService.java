package com.lawdesk.proceedings;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.api.BusinessRuleException;
import com.lawdesk.api.ConflictException;
import com.lawdesk.api.NotFoundException;
import com.lawdesk.cases.CaseLookup;
import com.lawdesk.security.CurrentActor;
import com.lawdesk.security.Permission;

/**
 * The post-judgment record (LD-061, R6 M1 first slice). It captures facts and drafts only: no end of a period, no duration, no
 * finality, no appeal decision and no next stage is computed or written here, because the legal settings and approvals those
 * need do not exist yet. Every write locks the judged proceeding, the same lock the judgment editor takes, and adds a case
 * timeline event naming what changed.
 */
@Service
class PostJudgmentService {

    static final String REGISTERED = "POSTJ_REGISTERED";
    static final String LITIGANT_ADDED = "POSTJ_LITIGANT_ADDED";
    static final String DRAFT_SAVED = "POSTJ_DEADLINE_DRAFT_SAVED";
    static final String DRAFT_VOIDED = "POSTJ_DEADLINE_DRAFT_VOIDED";

    private final JudicialRecords records;
    private final JudgmentRepository judgments;
    private final PostJudgmentRepository store;
    private final AppealRepository appeals;
    private final CaseLookup cases;
    private final CurrentActor currentActor;

    PostJudgmentService(JudicialRecords records, JudgmentRepository judgments, PostJudgmentRepository store, AppealRepository appeals,
            CaseLookup cases, CurrentActor currentActor) {
        this.appeals = appeals;
        this.records = records;
        this.judgments = judgments;
        this.store = store;
        this.cases = cases;
        this.currentActor = currentActor;
    }

    record Context(Judgment judgment, Proceeding proceeding) {

        UUID caseId() {
            return proceeding.getCaseId();
        }
    }

    @Transactional(readOnly = true)
    PostJudgmentRequests.View get(UUID judgmentId) {
        Judgment judgment = judgment(judgmentId);
        return view(new Context(judgment, records.proceeding(judgment.getProceedingId())));
    }

    @Transactional
    PostJudgmentRequests.View register(UUID judgmentId) {
        UUID actor = currentActor.require().id();
        Context context = locked(judgmentId);
        if (store.exists(judgmentId)) {
            throw new ConflictException("the judgment already has a post-judgment record");
        }
        String blocked = blockedBy(context);
        if (blocked != null) {
            throw new BusinessRuleException(blocked, "judgment " + judgmentId + " cannot get a post-judgment record");
        }
        // Source section 5: favourable waits for the period to pass; against and partly in favour prepare an appeal.
        String status = initialStatus(context.judgment());
        store.register(judgmentId, context.proceeding().getId(), context.caseId(), status, actor);
        store.addAuthority(judgmentId, context.caseId(), store.authorityName(context.caseId()), actor);
        int opponents = store.addOpponents(judgmentId, context.caseId(), null, null, actor);
        records.recordEvent(context.caseId(), REGISTERED, "Post-judgment record of the judgment of %s: status %s, %d opposing litigant(s)"
                .formatted(context.judgment().getJudgmentDate(), status, opponents));
        return view(context);
    }

    @Transactional
    PostJudgmentRequests.View addLitigant(UUID judgmentId, PostJudgmentRequests.Litigant request) {
        UUID actor = currentActor.require().id();
        Context context = registered(judgmentId);
        if (store.addOpponents(judgmentId, context.caseId(), request.partyId(), request.reason().strip(), actor) == 0) {
            throw new BusinessRuleException(Rules.NOT_AN_UNLISTED_OPPONENT,
                    "party " + request.partyId() + " is not an opposing party of the case that is missing here");
        }
        records.recordEvent(context.caseId(), LITIGANT_ADDED, fit("Opposing litigant added to the judgment of %s: %s"
                .formatted(context.judgment().getJudgmentDate(), request.reason().strip())));
        return view(context);
    }

    @Transactional
    PostJudgmentRequests.View saveDraft(UUID judgmentId, UUID litigantId, PostJudgmentRequests.Draft request) {
        UUID actor = currentActor.require().id();
        Context context = registered(judgmentId);
        String name = store.litigantName(judgmentId, litigantId).orElseThrow(() -> new NotFoundException("litigant"));
        String appealType = appealType(context.proceeding().getStage());
        if (appealType == null) {
            throw new BusinessRuleException(Rules.NO_FURTHER_APPEAL_LEVEL, "no appeal level follows " + context.proceeding().getStage());
        }
        if (request.startOn().isBefore(context.judgment().getJudgmentDate())) {
            throw new BusinessRuleException(Rules.PERIOD_STARTS_BEFORE_JUDGMENT, "the start precedes the judgment");
        }
        if (request.startBasis() == PostJudgmentRequests.StartBasis.JUDGMENT_DATE
                && !request.startOn().equals(context.judgment().getJudgmentDate())) {
            throw new BusinessRuleException(Rules.START_BASIS_MISMATCH, "a start counted from the judgment is the judgment's date");
        }
        String note = request.note() == null || request.note().isBlank() ? null : request.note().strip();
        String basis = request.startBasis().name();
        PostJudgmentRepository.Draft current = store.liveDraft(litigantId).orElse(null);
        String change;
        if (current == null) {
            if (request.version() != null) {
                throw new ConflictException("the draft no longer exists");
            }
            store.insertDraft(judgmentId, context.caseId(), litigantId, appealType, request.startOn(), basis, note, actor);
            change = "start %s (%s)".formatted(request.startOn(), basis);
        } else {
            if (request.version() == null
                    || store.updateDraft(current.id(), request.version(), request.startOn(), basis, note, actor) == 0) {
                throw new ConflictException("the draft was changed by someone else");
            }
            change = "start %s (%s) changed to %s (%s)".formatted(current.startOn(), current.startBasis(), request.startOn(), basis);
        }
        records.recordEvent(context.caseId(), DRAFT_SAVED, fit("Appeal-period draft of %s: %s".formatted(name, change)));
        return view(context);
    }

    /**
     * After an administrator corrected the judgment's date: a period counted from the judgment starts on the new date, one
     * counted from a notification that now would start before the judgment is voided with the reason, and the rest stay.
     * Returns how many drafts were moved and voided. No end of a period is computed here (no legal rule is approved).
     */
    @Transactional
    int[] recomputeDrafts(UUID judgmentId, UUID caseId, java.time.LocalDate newDate, String reason) {
        UUID actor = currentActor.require().id();
        int moved = 0;
        int voided = 0;
        for (PostJudgmentRepository.Draft draft : store.liveDraftsOf(judgmentId)) {
            if ("JUDGMENT_DATE".equals(draft.startBasis())) {
                if (!draft.startOn().equals(newDate)
                        && store.updateDraft(draft.id(), draft.version(), newDate, draft.startBasis(), draft.note(), actor) == 1) {
                    moved++;
                    records.recordEvent(caseId, DRAFT_SAVED, fit("Appeal-period draft start %s moved to %s: the judgment date was corrected"
                            .formatted(draft.startOn(), newDate)));
                }
            } else if (draft.startOn().isBefore(newDate)
                    && store.voidDraft(draft.id(), draft.version(), fit("judgment date corrected: " + reason), actor) == 1) {
                voided++;
                records.recordEvent(caseId, DRAFT_VOIDED, fit("Appeal-period draft (start %s) voided: the judgment date was corrected"
                        .formatted(draft.startOn())));
            }
        }
        return new int[] {moved, voided};
    }

    @Transactional
    PostJudgmentRequests.View voidDraft(UUID judgmentId, UUID litigantId, PostJudgmentRequests.Void request) {
        UUID actor = currentActor.require().id();
        Context context = registered(judgmentId);
        String name = store.litigantName(judgmentId, litigantId).orElseThrow(() -> new NotFoundException("litigant"));
        PostJudgmentRepository.Draft current = store.liveDraft(litigantId).orElseThrow(() -> new NotFoundException("draft"));
        if (store.voidDraft(current.id(), request.version(), request.reason().strip(), actor) == 0) {
            throw new ConflictException("the draft was changed by someone else");
        }
        records.recordEvent(context.caseId(), DRAFT_VOIDED, fit("Appeal-period draft of %s (start %s) voided: %s"
                .formatted(name, current.startOn(), request.reason().strip())));
        return view(context);
    }

    PostJudgmentRequests.View view(Context context) {
        UUID id = context.judgment().getId();
        String appealType = appealType(context.proceeding().getStage());
        return store.find(id)
                .map(r -> new PostJudgmentRequests.View(id, true, null, appealType, r.proceduralStatus(), r.citraDecision(),
                        r.judicialStatus(), r.version(), store.litigants(id), store.candidates(id, context.caseId()), store.history(id),
                        appeals.decisions(id), appeals.appeals(id, currentActor.has(Permission.DOCUMENT_VIEW)),
                        appealType == null ? List.of() : appeals.linkable(context.proceeding().getId(), appealType)))
                .orElseGet(() -> new PostJudgmentRequests.View(id, false, blockedBy(context), appealType, null, null, null, 0, List.of(),
                        List.of(), List.of(), List.of(), List.of(), List.of()));
    }

    /** Why this judgment cannot be registered, or null. */
    private String blockedBy(Context context) {
        Stage stage = context.proceeding().getStage();
        // LD-076 (owner decision): a judgment enters the record when it is wholly or partly against the authority, whatever its
        // outcome; when the effect is not determined it enters too, and the researcher decides "no appeal" with the reason.
        if (context.judgment().getEffectOnAuthority() == EffectOnAuthority.FULLY_FOR) {
            return Rules.OUTCOME_NOT_COVERED;
        }
        if (stage != Stage.FIRST_INSTANCE && stage != Stage.APPEAL && stage != Stage.CASSATION) {
            return Rules.STAGE_NOT_COVERED;
        }
        // An old record already marked final is not reopened by registering it.
        return context.judgment().isFinal() ? Rules.JUDGMENT_ALREADY_FINAL : null;
    }

    /** Against the authority, wholly or partly: an appeal is prepared; a judgment recorded before the effect existed keeps the old reading by outcome. */
    static String initialStatus(Judgment judgment) {
        boolean waits = judgment.getEffectOnAuthority() == null && judgment.getOutcome() == Outcome.IN_FAVOUR;
        return waits ? "AWAITING_APPEAL_PERIOD" : "PREPARING_APPEAL";
    }

    static String appealType(Stage stage) {
        return switch (stage) {
            case FIRST_INSTANCE -> "APPEAL";
            case APPEAL -> "CASSATION";
            default -> null;
        };
    }

    Context registered(UUID judgmentId) {
        Context context = locked(judgmentId);
        if (!store.exists(judgmentId)) {
            throw new NotFoundException("post-judgment record");
        }
        return context;
    }

    private Context locked(UUID judgmentId) {
        // The lock comes before the judgment is read, so the checks see what a concurrent editor committed. It also refuses a
        // user who may not change the case (404 when it is invisible).
        Proceeding proceeding = records.lockedProceeding(
                store.proceedingOf(judgmentId).orElseThrow(() -> new NotFoundException("judgment")));
        Context context = new Context(judgment(judgmentId), proceeding);
        if (cases.find(context.caseId()).map(c -> "ARCHIVED".equals(c.status())).orElse(false)) {
            throw new BusinessRuleException(Rules.CASE_READ_ONLY, "case " + context.caseId() + " is archived");
        }
        return context;
    }

    private Judgment judgment(UUID id) {
        return judgments.findById(id).orElseThrow(() -> new NotFoundException("judgment"));
    }

    static String fit(String summary) {
        return summary.length() <= 500 ? summary : summary.substring(0, 499) + "…";
    }
}
