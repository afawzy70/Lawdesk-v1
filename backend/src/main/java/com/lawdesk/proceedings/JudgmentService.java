package com.lawdesk.proceedings;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.api.BusinessRuleException;
import com.lawdesk.api.ConflictException;
import com.lawdesk.api.NotFoundException;
import com.lawdesk.pleadings.JudgmentClaims;
import com.lawdesk.security.ActorRef;
import com.lawdesk.security.CurrentActor;

/** Judgments and outcomes, LD-022: one judgment ends a proceeding (ASSUMPTION in the acceptance file). */
@Service
class JudgmentService {

    static final String JUDGMENT_RECORDED = "JUDGMENT_RECORDED";

    private final JudicialRecords records;
    private final JudgmentRepository judgments;
    private final CurrentActor currentActor;
    private final JudgmentDetails details;
    private final PostJudgmentRepository postJudgments;
    private final JudgmentClaims claims;

    JudgmentService(JudicialRecords records, JudgmentRepository judgments, CurrentActor currentActor,
            JudgmentDetails details, PostJudgmentRepository postJudgments, JudgmentClaims claims) {
        this.claims = claims;
        this.postJudgments = postJudgments;
        this.records = records;
        this.judgments = judgments;
        this.currentActor = currentActor;
        this.details = details;
    }

    @Transactional(readOnly = true)
    Page<JudgmentRequests.Response> list(UUID caseId, Pageable pageable) {
        records.requireCase(caseId);
        List<UUID> ids = records.proceedingsOf(caseId).stream().map(Proceeding::getId).toList();
        List<JudgmentRequests.Response> ordered = details.responses(judgments.findByProceedingIdIn(ids).stream()
                .sorted(Comparator.comparing(Judgment::getJudgmentDate).thenComparing(Judgment::getCreatedAt))
                .toList(), caseId);
        return JudicialRecords.page(ordered, pageable);
    }

    @Transactional(readOnly = true)
    JudgmentRequests.Response get(UUID id) {
        Judgment judgment = judgment(id);
        return details.response(judgment, records.proceeding(judgment.getProceedingId()).getCaseId());
    }

    @Transactional
    JudgmentRequests.Response create(UUID proceedingId, JudgmentRequests.Create request) {
        ActorRef actor = currentActor.require();
        Proceeding proceeding = records.lockedProceeding(proceedingId);
        if (judgments.existsByProceedingId(proceedingId)) {
            throw new ConflictException("the proceeding already has a judgment");
        }
        Judgment judgment = new Judgment(proceedingId, actor, JudicialRecords.now());
        decide(judgment, proceeding, request);
        describe(judgment, proceeding, request);
        Judgment stored = store(judgment);
        claims.recordWithNewJudgment(stored.getId(), proceeding.getCaseId(), proceedingId, stored.getJudgmentDate(),
                request.claimResults() == null ? List.of() : request.claimResults());
        records.recordEvent(proceeding.getCaseId(), JUDGMENT_RECORDED, "Judgment of %s (%s) in proceeding %s"
                .formatted(stored.getJudgmentDate(), stored.getOutcome(), proceeding.numberAndYear()));
        return details.response(stored, proceeding.getCaseId());
    }

    @Transactional
    JudgmentRequests.Response update(UUID id, JudgmentRequests.Update request) {
        ActorRef actor = currentActor.require();
        Judgment judgment = judgment(id);
        // Locked before the checks, so an appeal or cassation filed meanwhile is either seen here or waits (QAD-024).
        Proceeding proceeding = records.lockedProceeding(judgment.getProceedingId());
        if (judgment.getVersion() != request.version()) {
            throw new ConflictException("judgment was changed by someone else");
        }
        records.earliestChallengeFiling(proceeding.getId())
                .filter(filed -> filed.isBefore(request.decision().judgmentDate()))
                .ifPresent(filed -> {
                    throw new BusinessRuleException(Rules.JUDGMENT_AFTER_CHALLENGE_FILING,
                            "the judgment would come after the appeal or cassation filed against it on " + filed);
                });
        // LD-061: with a post-judgment record, date, outcome and finality stay as registered (the database refuses it too).
        JudgmentRequests.Create decision = request.decision();
        if (postJudgments.exists(id) && (!judgment.getJudgmentDate().equals(decision.judgmentDate())
                || judgment.getOutcome() != decision.outcome()
                || judgment.isFinal() != Boolean.TRUE.equals(decision.finalJudgment()))) {
            throw managed(id);
        }
        decide(judgment, proceeding, request.decision());
        describe(judgment, proceeding, request.decision());
        judgment.touch(actor, JudicialRecords.now());
        return details.response(store(judgment), proceeding.getCaseId());
    }

    /** What a correction changed, for the notice and the log. */
    record Corrected(JudgmentRequests.Response judgment, java.time.LocalDate dateBefore, Outcome outcomeBefore,
            boolean finalBefore, UUID caseId, boolean hadPostJudgmentRecord) {
    }

    /**
     * LD-076: the one way to change a judgment that has a post-judgment record, for a system administrator only (the caller
     * checks the right, the reason and the confirmation). The database guard stays: this names the judgment for its own
     * transaction. A judgment cannot come after an appeal or cassation filed against it, as for any other change.
     */
    @Transactional
    Corrected correctFrozen(UUID id, JudgmentRequests.Update request) {
        ActorRef actor = currentActor.require();
        Judgment judgment = judgment(id);
        Proceeding proceeding = records.lockedProceeding(judgment.getProceedingId());
        if (judgment.getVersion() != request.version()) {
            throw new ConflictException("judgment was changed by someone else");
        }
        records.earliestChallengeFiling(proceeding.getId())
                .filter(filed -> filed.isBefore(request.judgmentDate()))
                .ifPresent(filed -> {
                    throw new BusinessRuleException(Rules.JUDGMENT_AFTER_CHALLENGE_FILING,
                            "the judgment would come after the appeal or cassation filed against it on " + filed);
                });
        java.time.LocalDate dateBefore = judgment.getJudgmentDate();
        Outcome outcomeBefore = judgment.getOutcome();
        boolean finalBefore = judgment.isFinal();
        boolean frozen = postJudgments.exists(id);
        postJudgments.allowCorrection(id);
        decide(judgment, proceeding, request.decision());
        describe(judgment, proceeding, request.decision());
        judgment.touch(actor, JudicialRecords.now());
        JudgmentRequests.Response stored = details.response(store(judgment), proceeding.getCaseId());
        records.recordEvent(proceeding.getCaseId(), "JUDGMENT_CORRECTED", ("The judgment of %s was corrected by an administrator "
                + "(now %s, %s)").formatted(dateBefore, request.judgmentDate(), request.outcome()));
        return new Corrected(stored, dateBefore, outcomeBefore, finalBefore, proceeding.getCaseId(), frozen);
    }

    /** Names the deadline of the register that is the judgment's appeal deadline, or clears it (requirements section 9). */
    @Transactional
    JudgmentRequests.Response setAppealDeadline(UUID id, JudgmentRequests.AppealDeadlineBody body) {
        ActorRef actor = currentActor.require();
        Judgment judgment = judgment(id);
        Proceeding proceeding = records.lockedProceeding(judgment.getProceedingId());
        if (postJudgments.exists(id)) {
            throw managed(id);
        }
        details.checkAppealDeadline(body.deadlineId(), judgment);
        judgment.appealDeadline(body.deadlineId());
        judgment.touch(actor, JudicialRecords.now());
        records.recordEvent(proceeding.getCaseId(), "JUDGMENT_APPEAL_DEADLINE_SET", body.deadlineId() == null
                ? "The appeal deadline of the judgment of %s was cleared".formatted(judgment.getJudgmentDate())
                : "A deadline was named as the appeal deadline of the judgment of %s".formatted(judgment.getJudgmentDate()));
        return details.response(store(judgment), proceeding.getCaseId());
    }

    private static BusinessRuleException managed(UUID id) {
        return new BusinessRuleException(Rules.JUDGMENT_R6_MANAGED, "judgment " + id + " has a post-judgment record");
    }

    /** The extended fields (LD-051) are replaced only when the request carries them. */
    private void describe(Judgment judgment, Proceeding proceeding, JudgmentRequests.Create request) {
        if (request.details() != null) {
            details.check(request.details(), proceeding.getCaseId(), judgment);
            judgment.describe(request.details());
        }
    }

    private Judgment judgment(UUID id) {
        return judgments.findById(id).orElseThrow(() -> new NotFoundException("judgment"));
    }

    private static void decide(Judgment judgment, Proceeding proceeding, JudgmentRequests.Create request) {
        if (request.judgmentDate().isBefore(proceeding.getFilingDate())) {
            throw new BusinessRuleException(Rules.JUDGMENT_BEFORE_FILING, "the judgment precedes the filing");
        }
        String summary = request.summary() == null || request.summary().isBlank() ? null : request.summary().trim();
        judgment.decide(request.judgmentDate(), request.outcome(), request.effectOnAuthority(), summary, Boolean.TRUE.equals(request.finalJudgment()));
    }

    /** Flushes now, so a concurrent second judgment becomes a 409 instead of a failure at commit. */
    private Judgment store(Judgment judgment) {
        try {
            return judgments.saveAndFlush(judgment);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("the proceeding already has a judgment");
        }
    }
}
