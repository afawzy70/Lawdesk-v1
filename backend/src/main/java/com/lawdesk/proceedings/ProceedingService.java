package com.lawdesk.proceedings;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.api.BusinessRuleException;
import com.lawdesk.api.ConflictException;
import com.lawdesk.courts.CircuitLinks;
import com.lawdesk.courts.Court;
import com.lawdesk.security.ActorRef;
import com.lawdesk.security.CurrentActor;

/**
 * Proceedings of a case: first instance (LD-019), appeal (LD-020) and cassation (LD-021), with the ladder rules of
 * docs/delivery/PHASE-4-ACCEPTANCE.md. Appeal and cassation deadlines are recorded, not enforced (ASSUMPTION).
 */
@Service
class ProceedingService {

    static final String PROCEEDING_RECORDED = "PROCEEDING_RECORDED";

    /** Stands for "no proceeding yet" in the duplicate check, so the query never binds a null id. */
    private static final UUID NONE = new UUID(0, 0);

    private final JudicialRecords records;
    private final ProceedingRepository proceedings;
    private final JudgmentRepository judgments;
    private final SpecialDecisionRepository decisions;
    private final CurrentActor currentActor;
    private final CircuitLinks circuits;
    /** QAD-032: records of other modules dated against the filing date (Phase 5 hearings, expert referrals). */
    private final List<ProceedingDependentDates> dependents;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;
    private final jakarta.persistence.EntityManager entities;

    ProceedingService(JudicialRecords records, ProceedingRepository proceedings, JudgmentRepository judgments,
            SpecialDecisionRepository decisions, CurrentActor currentActor, CircuitLinks circuits,
            List<ProceedingDependentDates> dependents, org.springframework.jdbc.core.simple.JdbcClient jdbc,
            jakarta.persistence.EntityManager entities) {
        this.jdbc = jdbc;
        this.entities = entities;
        this.records = records;
        this.proceedings = proceedings;
        this.judgments = judgments;
        this.decisions = decisions;
        this.currentActor = currentActor;
        this.circuits = circuits;
        this.dependents = dependents;
    }

    @Transactional(readOnly = true)
    Page<ProceedingRequests.Response> list(UUID caseId, Pageable pageable) {
        records.requireCase(caseId);
        var ordered = records.proceedingsOf(caseId);
        Set<UUID> judged = judgments.findByProceedingIdIn(ordered.stream().map(Proceeding::getId).toList()).stream()
                .map(Judgment::getProceedingId).collect(Collectors.toSet());
        Map<UUID, Court> courts = new HashMap<>();
        Map<UUID, CircuitLinks.CircuitSummary> chosen = circuits.findAll(ordered.stream().map(Proceeding::getId).toList());
        return JudicialRecords.page(ordered, pageable).map(p -> ProceedingRequests.Response.of(p,
                courts.computeIfAbsent(p.getCourtId(), records::court), judged.contains(p.getId()), chosen.get(p.getId())));
    }

    @Transactional(readOnly = true)
    ProceedingRequests.Response get(UUID id) {
        return respond(records.proceeding(id));
    }

    @Transactional
    ProceedingRequests.Response create(UUID caseId, ProceedingRequests.Create request) {
        ActorRef actor = currentActor.require();
        records.requireCase(caseId);
        Court court = records.court(request.courtId());
        if (!court.isActive()) {
            throw new BusinessRuleException(Rules.COURT_INACTIVE, "court " + court.getCode() + " is deactivated");
        }
        requireLevel(request.stage(), court);
        CircuitLinks.CircuitSummary circuit = request.circuitId() == null ? null
                : circuits.requireUsable(request.circuitId(), court.getId());
        Optional<Judgment> parentJudgment = checkParent(caseId, request.stage(), request.parentProceedingId());
        requireFiledAfter(parentJudgment, request.filingDate());

        Proceeding proceeding = new Proceeding(caseId, request.stage(), request.parentProceedingId(), actor,
                JudicialRecords.now());
        place(proceeding, request.courtId(), request.courtCaseNumber(), request.courtCaseYear(), request.filingDate());
        proceeding.capacities(AuthorityCapacity.checked(request.stage(), request.authorityCapacities()));
        Proceeding stored = store(proceeding);
        if (circuit != null) {
            circuits.set(stored.getId(), circuit.id(), actor.id());
        }
        records.recordEvent(caseId, PROCEEDING_RECORDED, "%s proceeding %s at court %s".formatted(
                label(stored.getStage()), stored.numberAndYear(), court.getCode()));
        return ProceedingRequests.Response.of(stored, court, false, circuit);
    }

    @Transactional
    ProceedingRequests.Response update(UUID id, ProceedingRequests.Update request) {
        ActorRef actor = currentActor.require();
        // Child before parent: this proceeding, then the one it attacks (QAD-024).
        Proceeding proceeding = records.lockedProceeding(id);
        if (proceeding.getVersion() != request.version()) {
            throw new ConflictException("proceeding was changed by someone else");
        }
        Court court = records.court(request.courtId());
        // A court deactivated after recording may stay on the proceeding; moving to a deactivated court is refused.
        if (!court.isActive() && !court.getId().equals(proceeding.getCourtId())) {
            throw new BusinessRuleException(Rules.COURT_INACTIVE, "court " + court.getCode() + " is deactivated");
        }
        requireLevel(proceeding.getStage(), court);
        Optional<Judgment> own = judgments.findByProceedingId(id);
        if (own.isPresent() && own.get().getJudgmentDate().isBefore(request.filingDate())) {
            throw new BusinessRuleException(Rules.JUDGMENT_BEFORE_FILING, "the judgment would precede the filing");
        }
        if (decisions.earliestDecisionDate(id).filter(d -> d.isBefore(request.filingDate())).isPresent()) {
            throw new BusinessRuleException(Rules.DECISION_BEFORE_FILING, "a special decision would precede the filing");
        }
        // QAD-032: checked while this proceeding's row lock is held; the dependent modules take the same lock.
        for (ProceedingDependentDates dependent : dependents) {
            if (dependent.earliestDependentDate(id).filter(d -> d.isBefore(request.filingDate())).isPresent()) {
                throw new BusinessRuleException(dependent.rule(), "a dependent record would precede the filing");
            }
        }
        if (proceeding.getParentProceedingId() != null) {
            records.lockedProceeding(proceeding.getParentProceedingId());
            requireFiledAfter(judgments.findByProceedingId(proceeding.getParentProceedingId()), request.filingDate());
        }
        CircuitLinks.CircuitSummary circuit = chooseCircuit(id, court, request, actor);
        place(proceeding, request.courtId(), request.courtCaseNumber(), request.courtCaseYear(), request.filingDate());
        if (request.authorityCapacities() != null) {
            proceeding.capacities(AuthorityCapacity.checked(proceeding.getStage(), request.authorityCapacities()));
        }
        proceeding.touch(actor, JudicialRecords.now());
        return ProceedingRequests.Response.of(store(proceeding), court, own.isPresent(), circuit);
    }

    // ---- LD-076: the administrator's correction procedures --------------------------------------------------------------

    /** Corrects the court, number and year. The rule that one number is recorded once per court, year and stage stays. */
    @Transactional
    ProceedingRequests.Response correctNumber(UUID id, UUID courtId, String number, int year, long version) {
        Proceeding proceeding = records.lockedProceeding(id);
        return update(id, new ProceedingRequests.Update(courtId, number, year, proceeding.getFilingDate(), version, null,
                null, null));
    }

    /**
     * Corrects a stage recorded wrongly: its stage, the proceeding it attacks (or the mark that the earlier stages were never
     * recorded in the system) and its capacities. A stage with a judgment, a decision or a stage attacking it is refused: its
     * records stay as they are. The ladder rules and the court-level rule still apply to the new place.
     */
    @Transactional
    ProceedingRequests.Response correctStage(UUID id, Stage stage, UUID parentId, boolean unrecorded,
            List<String> capacities, long version) {
        ActorRef actor = currentActor.require();
        Proceeding proceeding = records.lockedProceeding(id);
        if (proceeding.getVersion() != version) {
            throw new ConflictException("proceeding was changed by someone else");
        }
        if (judgments.existsByProceedingId(id) || decisions.earliestDecisionDate(id).isPresent()
                || proceedings.earliestChallengeFiling(id).isPresent()) {
            throw new BusinessRuleException(Rules.STAGE_HAS_RECORDS,
                    "the stage has a judgment, a decision or a stage attacking it; correct those first");
        }
        Court court = records.court(proceeding.getCourtId());
        requireLevel(stage, court);
        Optional<Judgment> parentJudgment = Optional.empty();
        if (unrecorded) {
            requireUnrecordedStart(proceeding.getCaseId(), stage, parentId, id);
        } else {
            parentJudgment = checkParent(proceeding.getCaseId(), stage, parentId);
            requireFiledAfter(parentJudgment, proceeding.getFilingDate());
        }
        if (proceedings.numberTaken(proceeding.getCourtId(), proceeding.getCourtCaseYear(),
                proceeding.getCourtCaseNumber(), stage, id)) {
            throw new ConflictException("number and year already recorded at this court for that stage");
        }
        List<String> checked = AuthorityCapacity.checked(stage, capacities);
        jdbc.sql("""
                        update proceeding set stage = :stage, parent_proceeding_id = :parent, earlier_stages_unrecorded = :unrecorded,
                               authority_capacities = cast(:capacities as text[]), version = version + 1, updated_at = now(),
                               updated_by = :actor
                        where id = :id""")
                .param("stage", stage.name()).param("parent", unrecorded ? null : parentId, java.sql.Types.OTHER)
                .param("unrecorded", unrecorded).param("capacities", checked == null ? null : "{" + String.join(",", checked) + "}")
                .param("actor", actor.id()).param("id", id).update();
        entities.flush();
        entities.refresh(proceeding);
        records.recordEvent(proceeding.getCaseId(), "PROCEEDING_STAGE_CORRECTED", "Proceeding %s is now a %s stage"
                .formatted(proceeding.numberAndYear(), label(stage).toLowerCase()));
        return respond(proceeding);
    }

    /** A case that starts at an appeal or a cassation because the earlier stages were never recorded in the system. */
    @Transactional
    ProceedingRequests.Response createUnrecorded(UUID caseId, ProceedingRequests.Create request) {
        ActorRef actor = currentActor.require();
        records.requireCase(caseId);
        Court court = records.court(request.courtId());
        if (!court.isActive()) {
            throw new BusinessRuleException(Rules.COURT_INACTIVE, "court " + court.getCode() + " is deactivated");
        }
        requireLevel(request.stage(), court);
        requireUnrecordedStart(caseId, request.stage(), request.parentProceedingId(), null);
        Proceeding proceeding = new Proceeding(caseId, request.stage(), null, actor, JudicialRecords.now());
        proceeding.earlierStagesUnrecorded(true);
        place(proceeding, request.courtId(), request.courtCaseNumber(), request.courtCaseYear(), request.filingDate());
        proceeding.capacities(AuthorityCapacity.checked(request.stage(), request.authorityCapacities()));
        Proceeding stored = store(proceeding);
        records.recordEvent(caseId, PROCEEDING_RECORDED, "%s proceeding %s at court %s (earlier stages not recorded in the system)"
                .formatted(label(stored.getStage()), stored.numberAndYear(), court.getCode()));
        return ProceedingRequests.Response.of(stored, court, false, null);
    }

    /** Only an appeal or a cassation can start so, and not when the stage right before it is recorded: that one is chosen instead. */
    private void requireUnrecordedStart(UUID caseId, Stage stage, UUID parentId, UUID self) {
        if (parentId != null) {
            throw new BusinessRuleException(Rules.UNRECORDED_START_NOT_ALLOWED, "a stage with unrecorded earlier stages has no parent");
        }
        Stage before = switch (stage) {
            case APPEAL -> Stage.FIRST_INSTANCE;
            case CASSATION -> Stage.APPEAL;
            default -> null;
        };
        if (before == null) {
            throw new BusinessRuleException(Rules.UNRECORDED_START_NOT_ALLOWED, "only an appeal or a cassation can start a case");
        }
        boolean recorded = records.proceedingsOf(caseId).stream()
                .anyMatch(p -> !p.getId().equals(self) && p.getStage() == before);
        if (recorded) {
            throw new BusinessRuleException(Rules.UNRECORDED_START_NOT_ALLOWED,
                    "the " + before + " stage is recorded on the case; attach this stage to it instead");
        }
    }

    private ProceedingRequests.Response respond(Proceeding p) {
        return ProceedingRequests.Response.of(p, records.court(p.getCourtId()),
                judgments.existsByProceedingId(p.getId()), circuits.find(p.getId()).orElse(null));
    }

    /**
     * LD-060: the circuit after an update. No field keeps the recorded circuit, but never one of another court; a new
     * one must belong to the court and be active; {@code clearCircuit} removes it. Returns what is recorded afterwards.
     */
    private CircuitLinks.CircuitSummary chooseCircuit(UUID id, Court court, ProceedingRequests.Update request,
            ActorRef actor) {
        boolean clear = Boolean.TRUE.equals(request.clearCircuit());
        if (clear && request.circuitId() != null) {
            throw new com.lawdesk.api.FieldErrorException("clearCircuit", "AssertFalse");
        }
        Optional<CircuitLinks.CircuitSummary> current = circuits.find(id);
        if (clear) {
            circuits.clear(id);
            return null;
        }
        if (request.circuitId() == null) {
            if (current.isPresent() && !current.get().courtId().equals(court.getId())) {
                throw new BusinessRuleException(CircuitLinks.CIRCUIT_COURT_MISMATCH,
                        "the recorded circuit belongs to another court; choose a circuit of the new court or clear it");
            }
            return current.orElse(null);
        }
        if (current.isPresent() && current.get().id().equals(request.circuitId())) {
            if (!current.get().courtId().equals(court.getId())) {
                throw new BusinessRuleException(CircuitLinks.CIRCUIT_COURT_MISMATCH, "the circuit belongs to another court");
            }
            // An already chosen circuit that was deactivated since stays on the proceeding.
            return current.get();
        }
        CircuitLinks.CircuitSummary chosen = circuits.requireUsable(request.circuitId(), court.getId());
        circuits.set(id, chosen.id(), actor.id());
        return chosen;
    }

    private static void requireLevel(Stage stage, Court court) {
        if (court.getLevel() != stage.courtLevel()) {
            throw new BusinessRuleException(Rules.COURT_LEVEL_MISMATCH,
                    "a " + stage + " proceeding cannot be heard by a " + court.getLevel() + " court");
        }
    }

    /**
     * The ladder: first instance has no parent; an appeal attacks a judged first-instance proceeding and a cassation a
     * judged appeal, both of the same case. Returns the parent's judgment, if there is a parent.
     */
    private Optional<Judgment> checkParent(UUID caseId, Stage stage, UUID parentId) {
        if (stage == Stage.FIRST_INSTANCE) {
            if (parentId != null) {
                throw new BusinessRuleException(Rules.FIRST_INSTANCE_HAS_NO_PARENT, "first instance has no parent");
            }
            return Optional.empty();
        }
        if (parentId == null) {
            throw new BusinessRuleException(Rules.PARENT_PROCEEDING_REQUIRED, stage + " needs a parent proceeding");
        }
        // Locked so the parent's judgment cannot move while this proceeding is checked against it (QAD-024).
        Proceeding parent = records.lockedProceeding(parentId);
        if (!parent.getCaseId().equals(caseId)) {
            throw new BusinessRuleException(Rules.PARENT_PROCEEDING_OTHER_CASE, "parent belongs to another case");
        }
        if (stage != Stage.APPEAL && stage != Stage.CASSATION) {
            // A constitutional, enforcement or grievance track: a parent of the same case is enough (owner decision D2).
            return Optional.empty();
        }
        Stage expected = stage == Stage.APPEAL ? Stage.FIRST_INSTANCE : Stage.APPEAL;
        if (parent.getStage() != expected) {
            throw new BusinessRuleException(stage == Stage.APPEAL ? Rules.APPEAL_PARENT_NOT_FIRST_INSTANCE
                    : Rules.CASSATION_PARENT_NOT_APPEAL, stage + " must follow " + expected);
        }
        Optional<Judgment> judgment = judgments.findByProceedingId(parentId);
        if (judgment.isEmpty()) {
            throw new BusinessRuleException(stage == Stage.APPEAL ? Rules.APPEAL_REQUIRES_FIRST_INSTANCE_JUDGMENT
                    : Rules.CASSATION_REQUIRES_APPEAL_JUDGMENT, "the parent proceeding has no judgment yet");
        }
        return judgment;
    }

    private static void requireFiledAfter(Optional<Judgment> parentJudgment, LocalDate filingDate) {
        if (parentJudgment.isPresent() && filingDate.isBefore(parentJudgment.get().getJudgmentDate())) {
            throw new BusinessRuleException(Rules.FILED_BEFORE_PARENT_JUDGMENT,
                    "filed before the judgment it attacks");
        }
    }

    private void place(Proceeding proceeding, UUID courtId, String number, int year, LocalDate filingDate) {
        String trimmed = number.trim();
        UUID self = proceeding.getId() == null ? NONE : proceeding.getId();
        if (proceedings.numberTaken(courtId, year, trimmed, proceeding.getStage(), self)) {
            throw new ConflictException("number and year already recorded at this court");
        }
        proceeding.place(courtId, trimmed, year, filingDate);
    }

    /** Flushes now, so a concurrent duplicate becomes a 409 instead of a failure at commit. */
    private Proceeding store(Proceeding proceeding) {
        try {
            return proceedings.saveAndFlush(proceeding);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("number and year already recorded at this court");
        }
    }

    private static String label(Stage stage) {
        return switch (stage) {
            case FIRST_INSTANCE -> "First-instance";
            case APPEAL -> "Appeal";
            case CASSATION -> "Cassation";
            case CONSTITUTIONAL -> "Constitutional";
            case ENFORCEMENT -> "Enforcement";
            case GRIEVANCE -> "Grievance";
        };
    }
}
