package com.lawdesk.hearings;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.api.BusinessRuleException;
import com.lawdesk.api.ConflictException;
import com.lawdesk.api.FieldErrorException;
import com.lawdesk.api.NotFoundException;
import com.lawdesk.cases.CaseAccessPolicy;
import com.lawdesk.cases.CaseLookup;
import com.lawdesk.cases.CaseReviewers;
import com.lawdesk.cases.CaseSummary;
import com.lawdesk.courts.Court;
import com.lawdesk.courts.CourtService;
import com.lawdesk.notifications.NotificationPublisher;
import com.lawdesk.notifications.NotificationTypes;
import com.lawdesk.proceedings.ProceedingLookup;
import com.lawdesk.proceedings.ProceedingLookup.ProceedingSummary;
import com.lawdesk.security.ActorRef;
import com.lawdesk.security.CurrentActor;
import com.lawdesk.security.Permission;
import com.lawdesk.users.UserDirectory;

/**
 * Hearings of a proceeding (LD-024, docs/delivery/PHASE-5-ACCEPTANCE.md): scheduling, rescheduling, the result of a
 * hearing and the next hearing an adjournment creates. Cases, proceedings and courts are read through the ports of
 * Workstreams B and C; every recording write adds a case timeline entry in the same transaction.
 */
@Service
class HearingService {

    static final String HEARING_SCHEDULED = "HEARING_SCHEDULED";
    static final String HEARING_RESCHEDULED = "HEARING_RESCHEDULED";

    /** Hearings further ahead than this are taken for a mistyped year (ASSUMPTION). */
    private static final int YEARS_AHEAD = 2;
    /** The calendar shows the next 30 days unless asked otherwise, and at most 366 days at once (ASSUMPTION). */
    private static final int DEFAULT_WINDOW_DAYS = 30;
    private static final int MAX_WINDOW_DAYS = 366;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern(HearingRequests.TIME);

    private final HearingRepository hearings;
    private final CaseLookup cases;
    private final CaseAccessPolicy access;
    private final ProceedingLookup proceedings;
    private final CourtService courts;
    private final CurrentActor currentActor;
    private final UserDirectory users;
    private final NotificationPublisher notifications;
    private final AssigneeRequests requests;
    private final CaseReviewers supervisors;

    HearingService(HearingRepository hearings, CaseLookup cases, CaseAccessPolicy access, ProceedingLookup proceedings,
            CourtService courts, CurrentActor currentActor, UserDirectory users, NotificationPublisher notifications,
            AssigneeRequests requests, CaseReviewers supervisors) {
        this.requests = requests;
        this.supervisors = supervisors;
        this.users = users;
        this.notifications = notifications;
        this.hearings = hearings;
        this.cases = cases;
        this.access = access;
        this.proceedings = proceedings;
        this.courts = courts;
        this.currentActor = currentActor;
    }

    @Transactional
    HearingRequests.Response create(UUID proceedingId, HearingRequests.Create request) {
        ActorRef actor = currentActor.require();
        ProceedingSummary proceeding = lockedProceeding(proceedingId);
        CaseSummary legalCase = writableCase(proceeding.caseId());
        LocalDate today = LegalDay.today();
        requireWithinReach("hearingDate", request.hearingDate(), today);
        requireAfterFiling(proceeding, request.hearingDate());

        Hearing hearing = new Hearing(proceeding.caseId(), proceedingId, null, actor, LegalDay.now());
        hearing.plan(request.hearingDate(), request.hearingTime(), request.purpose(), request.notes());
        requireMember(request.responsibleMemberId());
        boolean held = needsApproval(proceeding.caseId(), null, request.responsibleMemberId(), actor);
        hearing.describe(request.chamber(), request.kind(), request.judgeOrExpert(),
                held ? null : request.responsibleMemberId(), request.attendees(), request.proceedingsSummary(),
                request.opponentsRequests(), request.requiredAction());
        Hearing stored = store(hearing);
        cases.recordWorkEvent(proceeding.caseId(), HEARING_SCHEDULED, "Hearing scheduled for %s (%s) in proceeding %s"
                .formatted(stored.getHearingDate(), stored.getPurpose(), numberOf(proceeding)));
        if (held) {
            ask(stored, legalCase, request.responsibleMemberId(), actor);
        }
        return new Lookups().respond(stored, legalCase, proceeding, null, today);
    }

    @Transactional(readOnly = true)
    HearingRequests.Response get(UUID id) {
        Hearing hearing = hearings.findById(id).orElseThrow(() -> new NotFoundException("hearing"));
        return new Lookups().respond(hearing, LegalDay.today());
    }

    @Transactional(readOnly = true)
    Page<HearingRequests.Response> forCase(UUID caseId, Pageable pageable) {
        if (cases.find(caseId).isEmpty()) {
            throw new NotFoundException("case");
        }
        return respond(hearings.findForCase(caseId, unsorted(pageable)));
    }

    @Transactional(readOnly = true)
    Page<HearingRequests.Response> calendar(LocalDate from, LocalDate to, HearingStatus status, Pageable pageable) {
        LocalDate start = from == null ? LegalDay.today() : from;
        LocalDate end = to == null ? start.plusDays(DEFAULT_WINDOW_DAYS) : to;
        if (end.isBefore(start) || ChronoUnit.DAYS.between(start, end) > MAX_WINDOW_DAYS) {
            throw new FieldErrorException("to", "Range");
        }
        return respond(hearings.findBetween(start, end, status, access.scope(), unsorted(pageable)));
    }

    @Transactional
    HearingRequests.Response update(UUID id, HearingRequests.Update request) {
        ActorRef actor = currentActor.require();
        Hearing hearing = lockedCurrent(id, request.version());
        CaseSummary legalCase = writableCase(hearing.getCaseId());
        requireScheduled(hearing);
        LocalDate today = LegalDay.today();
        requireWithinReach("hearingDate", request.hearingDate(), today);
        ProceedingSummary proceeding = lockedProceeding(hearing.getProceedingId());
        requireAfterFiling(proceeding, request.hearingDate());
        if (hearing.getAdjournedFromId() != null) {
            Hearing previous = hearings.findById(hearing.getAdjournedFromId()).orElseThrow();
            requireLater(previous, request.hearingDate());
        }

        boolean moved = !request.hearingDate().equals(hearing.getHearingDate())
                || !Objects.equals(request.hearingTime(), hearing.getHearingTime());
        hearing.plan(request.hearingDate(), request.hearingTime(), request.purpose(), request.notes());
        requireMember(request.responsibleMemberId());
        UUID current = hearing.getResponsibleMemberId();
        boolean changed = !Objects.equals(current, request.responsibleMemberId());
        boolean held = changed && needsApproval(hearing.getCaseId(), current, request.responsibleMemberId(), actor);
        hearing.describe(request.chamber(), request.kind(), request.judgeOrExpert(),
                held ? current : request.responsibleMemberId(), request.attendees(), request.proceedingsSummary(),
                request.opponentsRequests(), request.requiredAction());
        hearing.touch(actor, LegalDay.now());
        Hearing stored = store(hearing);
        if (held) {
            ask(stored, legalCase, request.responsibleMemberId(), actor);
        } else if (changed) {
            requests.lapse(id, actor.id());
        }
        if (moved) {
            cases.recordWorkEvent(hearing.getCaseId(), HEARING_RESCHEDULED, "Hearing in proceeding %s moved to %s%s"
                    .formatted(numberOf(proceeding), stored.getHearingDate(), timeSuffix(stored.getHearingTime())));
        }
        Lookups lookups = new Lookups();
        return lookups.respond(stored, legalCase, proceeding, lookups.nextOf(stored.getId()), today);
    }

    /** Hands a scheduled hearing to another member without touching its date (the one-click answer to a calendar conflict). */
    @Transactional
    HearingRequests.Response reassign(UUID id, HearingRequests.Reassign request) {
        ActorRef actor = currentActor.require();
        Hearing hearing = request.version() == null
                ? hearings.lockById(id).orElseThrow(() -> new NotFoundException("hearing"))
                : lockedCurrent(id, request.version());
        CaseSummary legalCase = writableCase(hearing.getCaseId());
        requireScheduled(hearing);
        if (users.find(request.memberId()).isEmpty()) {
            throw new FieldErrorException("memberId", "Invalid");
        }
        if (request.memberId().equals(hearing.getResponsibleMemberId())) {
            throw new BusinessRuleException("HEARING_ALREADY_ASSIGNED", "the member is already responsible for the hearing");
        }
        ProceedingSummary proceeding = lockedProceeding(hearing.getProceedingId());
        Hearing stored = hearing;
        if (needsApproval(hearing.getCaseId(), hearing.getResponsibleMemberId(), request.memberId(), actor)) {
            ask(hearing, legalCase, request.memberId(), actor);
        } else {
            requests.lapse(id, actor.id());
            stored = handOver(hearing, proceeding, request.memberId(), actor);
        }
        Lookups lookups = new Lookups();
        return lookups.respond(stored, legalCase, proceeding, lookups.nextOf(stored.getId()), LegalDay.today());
    }

    /** The open requests the signed-in supervisor may decide. */
    @Transactional(readOnly = true)
    List<AssigneeRequests.Pending> pendingAssignees(UUID caseId) {
        return requests.pending(access.changeable("c"), caseId, currentActor.require().id());
    }

    /** The supervisor approves (the hearing changes hands) or rejects (it does not) an assistant's request. */
    @Transactional
    void decideAssignee(UUID requestId, HearingRequests.AssigneeDecision decision) {
        ActorRef actor = currentActor.require();
        AssigneeRequests.Open request = requests.find(requestId);
        if (request == null) {
            throw new NotFoundException("assignee request");
        }
        Hearing hearing = hearings.lockById(request.hearingId()).orElseThrow(() -> new NotFoundException("hearing"));
        access.requireDistribute(request.caseId(), Permission.ASSIGN_CASE);
        CaseSummary legalCase = writableCase(request.caseId());
        requireScheduled(hearing);
        if (request.requestedBy().equals(actor.id())) {
            throw new BusinessRuleException(Rules.HEARING_ASSIGNEE_OWN_REQUEST, "somebody else decides this request");
        }
        // Read again under the hearing's lock: the request may have been decided or overtaken meanwhile.
        if (!requests.decide(requestId, decision.approve(), decision.note(), actor.id())) {
            throw new ConflictException("the request was decided already");
        }
        ProceedingSummary proceeding = lockedProceeding(hearing.getProceedingId());
        if (decision.approve()) {
            requireMember(request.memberId());
            handOver(hearing, proceeding, request.memberId(), actor);
        } else {
            cases.recordWorkEvent(hearing.getCaseId(), "HEARING_ASSIGNEE_REJECTED",
                    "Change of responsible member for the hearing of %s in proceeding %s rejected"
                            .formatted(hearing.getHearingDate(), numberOf(proceeding)));
        }
        notifications.publish(request.requestedBy(), NotificationTypes.HEARING_ASSIGNEE_DECIDED, request.caseId(),
                "HEARING:" + hearing.getId(), Map.of("caseReferenceNo", legalCase.referenceNo(),
                        "hearingDate", hearing.getHearingDate().toString()), requestId.toString());
    }

    @Transactional
    HearingRequests.Response recordResult(UUID id, HearingRequests.Result request) {
        ActorRef actor = currentActor.require();
        Hearing hearing = lockedCurrent(id, request.version());
        CaseSummary legalCase = writableCase(hearing.getCaseId());
        requireScheduled(hearing);
        ProceedingSummary proceeding = lockedProceeding(hearing.getProceedingId());
        HearingStatus outcome = request.status().hearingStatus();
        LocalDate today = LegalDay.today();
        boolean noDate = request.noDate();
        if (outcome != HearingStatus.ADJOURNED) {
            refuseNextHearing(request);
            if (noDate) {
                throw new FieldErrorException("noNextDate", "Null");
            }
            if (request.adjournmentReason() != null) {
                throw new FieldErrorException("adjournmentReason", "Null");
            }
            if (request.noNextDateReason() != null) {
                throw new FieldErrorException("noNextDateReason", "Null");
            }
        }
        if (outcome != HearingStatus.CANCELLED && hearing.getHearingDate().isAfter(today)) {
            throw new BusinessRuleException(Rules.HEARING_NOT_YET_HELD, "the hearing day has not come yet");
        }
        if (outcome == HearingStatus.ADJOURNED && noDate) {
            // The court set no date: it is recorded with its reason and the case goes to the follow-up list. No date is guessed.
            if (request.noNextDateReason() == null) {
                throw new FieldErrorException("noNextDateReason", "NotNull");
            }
            refuseNextHearing(request);
        } else if (outcome == HearingStatus.ADJOURNED) {
            if (request.noNextDateReason() != null) {
                throw new FieldErrorException("noNextDateReason", "Null");
            }
            if (request.nextHearingDate() == null) {
                throw new FieldErrorException("nextHearingDate", "NotNull");
            }
            requireWithinReach("nextHearingDate", request.nextHearingDate(), today);
            requireLater(hearing, request.nextHearingDate());
            requireAfterFiling(proceeding, request.nextHearingDate());
        }

        hearing.recordResult(outcome, request.decision(), actor, LegalDay.now());
        hearing.recordProceedings(request.attendees(), request.proceedingsSummary(), request.opponentsRequests(),
                request.requiredAction());
        if (outcome == HearingStatus.ADJOURNED) {
            hearing.adjournment(request.adjournmentReason(), noDate, request.noNextDateReason());
        }
        Hearing stored = store(hearing);
        requests.lapse(id, actor.id());
        String held = "Hearing of %s in proceeding %s".formatted(stored.getHearingDate(), numberOf(proceeding));
        UUID nextId = null;
        if (outcome == HearingStatus.ADJOURNED && noDate) {
            cases.recordWorkEvent(hearing.getCaseId(), "HEARING_ADJOURNED", held + " adjourned without a next date");
            notifications.publishHearingWithoutDate(stored.getId(), actor.id());
        } else if (outcome == HearingStatus.ADJOURNED) {
            Hearing next = continuation(hearing, request.nextHearingDate(), request.nextHearingTime(),
                    request.nextHearingPurpose(), actor);
            nextId = store(next).getId();
            cases.recordWorkEvent(hearing.getCaseId(), "HEARING_ADJOURNED", held + " adjourned to "
                    + request.nextHearingDate() + timeSuffix(request.nextHearingTime()));
        } else {
            cases.recordWorkEvent(hearing.getCaseId(), "HEARING_" + outcome.name(), held + " "
                    + outcome.name().toLowerCase(Locale.ROOT));
        }
        return new Lookups().respond(stored, legalCase, proceeding, nextId, today);
    }

    /** Adjourned hearings the court gave no next date, of the cases the user sees (the follow-up list). */
    @Transactional(readOnly = true)
    Page<HearingRequests.Response> followUp(Pageable pageable) {
        return respond(hearings.findFollowUp(access.scope(), unsorted(pageable)));
    }

    /** Schedules the next hearing of an adjourned hearing that had no date; the follow-up ends, nothing recorded is rewritten. */
    @Transactional
    HearingRequests.Response scheduleNext(UUID id, HearingRequests.NextHearing request) {
        ActorRef actor = currentActor.require();
        Hearing hearing = hearings.lockById(id).orElseThrow(() -> new NotFoundException("hearing"));
        CaseSummary legalCase = writableCase(hearing.getCaseId());
        if (hearing.getVersion() != request.version()) {
            throw new ConflictException("hearing was changed by someone else");
        }
        if (!hearing.isFollowUpFlag() || hearings.findByAdjournedFromId(id).isPresent()) {
            throw new BusinessRuleException(Rules.HEARING_NOT_AWAITING_DATE, "the hearing is not waiting for a next date");
        }
        LocalDate today = LegalDay.today();
        ProceedingSummary proceeding = lockedProceeding(hearing.getProceedingId());
        requireWithinReach("hearingDate", request.hearingDate(), today);
        requireLater(hearing, request.hearingDate());
        requireAfterFiling(proceeding, request.hearingDate());
        Hearing next = continuation(hearing, request.hearingDate(), request.hearingTime(), request.purpose(), actor);
        Hearing stored = store(next);
        hearing.endFollowUp(actor, LegalDay.now());
        store(hearing);
        cases.recordWorkEvent(hearing.getCaseId(), "HEARING_NEXT_SET", "Next hearing of %s set for %s%s".formatted(
                hearing.getHearingDate(), stored.getHearingDate(), timeSuffix(stored.getHearingTime())));
        return new Lookups().respond(stored, legalCase, proceeding, null, today);
    }

    /** The separate record of the hearing an adjournment leads to; it carries the setting of the one it continues. */
    private static Hearing continuation(Hearing previous, LocalDate date, LocalTime time, HearingPurpose purpose,
            ActorRef actor) {
        Hearing next = new Hearing(previous.getCaseId(), previous.getProceedingId(), previous.getId(), actor, LegalDay.now());
        next.plan(date, time, purpose == null ? previous.getPurpose() : purpose, null);
        next.describe(previous.getChamber(), previous.getKind(), previous.getJudgeOrExpert(),
                previous.getResponsibleMemberId(), null, null, null, null);
        return next;
    }

    /**
     * True when the signed-in user only assists on the case and is not merely taking a hearing nobody is responsible
     * for: the change then waits for the head of the department. An assistant never leaves a hearing without a member.
     */
    private boolean needsApproval(UUID caseId, UUID current, UUID wanted, ActorRef actor) {
        if (access.mayChange(caseId) || (current == null && (wanted == null || wanted.equals(actor.id())))) {
            return false;
        }
        if (wanted == null) {
            throw new BusinessRuleException(Rules.HEARING_ASSIGNEE_REQUIRED, "name the member who takes the hearing");
        }
        return true;
    }

    /** Stores the request, replacing an open one for another member, and tells the supervisors of the case. */
    private void ask(Hearing hearing, CaseSummary legalCase, UUID member, ActorRef actor) {
        AssigneeRequests.Open open = requests.openFor(hearing.getId());
        if (open != null && open.memberId().equals(member)) {
            return;
        }
        requests.lapse(hearing.getId(), actor.id());
        UUID requestId = requests.add(hearing.getId(), hearing.getCaseId(), member, actor.id());
        cases.recordWorkEvent(hearing.getCaseId(), "HEARING_ASSIGNEE_REQUESTED",
                "Change of responsible member requested for the hearing of %s".formatted(hearing.getHearingDate()));
        for (UUID supervisor : supervisors.holding(Permission.ASSIGN_CASE, hearing.getCaseId())) {
            notifications.publish(supervisor, NotificationTypes.HEARING_ASSIGNEE_REQUESTED, hearing.getCaseId(),
                    "HEARING:" + hearing.getId(), Map.of("caseReferenceNo", legalCase.referenceNo(),
                            "hearingDate", hearing.getHearingDate().toString()), requestId.toString());
        }
    }

    private Hearing handOver(Hearing hearing, ProceedingSummary proceeding, UUID member, ActorRef actor) {
        hearing.reassignTo(member);
        hearing.touch(actor, LegalDay.now());
        Hearing stored = store(hearing);
        cases.recordWorkEvent(hearing.getCaseId(), "HEARING_REASSIGNED", "Hearing of %s in proceeding %s reassigned"
                .formatted(stored.getHearingDate(), numberOf(proceeding)));
        return stored;
    }

    private void requireMember(UUID userId) {
        if (userId != null && users.find(userId).isEmpty()) {
            throw new FieldErrorException("responsibleMemberId", "Invalid");
        }
    }

    private Hearing lockedCurrent(UUID id, long version) {
        Hearing hearing = hearings.lockById(id).orElseThrow(() -> new NotFoundException("hearing"));
        // Access first: a user who cannot see the case must learn nothing about the hearing, not even that its version differs.
        writableCase(hearing.getCaseId());
        if (hearing.getVersion() != version) {
            throw new ConflictException("hearing was changed by someone else");
        }
        return hearing;
    }

    private CaseSummary writableCase(UUID caseId) {
        CaseSummary legalCase = cases.find(caseId).orElseThrow(() -> new NotFoundException("case"));
        access.requireWork(caseId);
        if (!com.lawdesk.security.AdminOverride.active() && "ARCHIVED".equals(legalCase.status())) {
            throw new BusinessRuleException(Rules.CASE_ARCHIVED, "an archived case is read-only");
        }
        return legalCase;
    }

    /**
     * The proceeding, row-locked until the transaction ends (QAD-032): the lock a filing-date correction takes, so a
     * hearing's date is compared with the committed filing date and a correction cannot slip in between.
     */
    private ProceedingSummary lockedProceeding(UUID id) {
        return proceedings.lockForUpdate(id).orElseThrow(() -> new NotFoundException("proceeding"));
    }

    private ProceedingSummary proceeding(UUID id) {
        return proceedings.find(id).orElseThrow(() -> new NotFoundException("proceeding"));
    }

    private static void requireScheduled(Hearing hearing) {
        if (hearing.getStatus() != HearingStatus.SCHEDULED) {
            throw new BusinessRuleException(Rules.HEARING_NOT_SCHEDULED, "the hearing already has a result");
        }
    }

    private static void requireWithinReach(String field, LocalDate date, LocalDate today) {
        if (date.isAfter(today.plusYears(YEARS_AHEAD))) {
            throw new FieldErrorException(field, "Range");
        }
    }

    private static void requireAfterFiling(ProceedingSummary proceeding, LocalDate date) {
        if (date.isBefore(proceeding.filingDate())) {
            throw new BusinessRuleException(Rules.HEARING_BEFORE_FILING, "a hearing cannot precede the filing");
        }
    }

    private static void requireLater(Hearing previous, LocalDate date) {
        if (!date.isAfter(previous.getHearingDate())) {
            throw new BusinessRuleException(Rules.ADJOURNMENT_NOT_LATER, "the next hearing must follow the adjourned one");
        }
    }

    private static void refuseNextHearing(HearingRequests.Result request) {
        if (request.nextHearingDate() != null) {
            throw new FieldErrorException("nextHearingDate", "Null");
        }
        if (request.nextHearingTime() != null) {
            throw new FieldErrorException("nextHearingTime", "Null");
        }
        if (request.nextHearingPurpose() != null) {
            throw new FieldErrorException("nextHearingPurpose", "Null");
        }
    }

    /** Flushes now, so a hearing on a day already taken becomes a 409 instead of a failure at commit. */
    private Hearing store(Hearing hearing) {
        try {
            return hearings.saveAndFlush(hearing);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("the proceeding already has a hearing on that day");
        }
    }

    private Page<HearingRequests.Response> respond(Page<Hearing> page) {
        Lookups lookups = new Lookups();
        Map<UUID, UUID> next = hearings.findByAdjournedFromIdIn(page.map(Hearing::getId).getContent()).stream()
                .collect(Collectors.toMap(Hearing::getAdjournedFromId, Hearing::getId));
        LocalDate today = LegalDay.today();
        return page.map(h -> lookups.respond(h, lookups.legalCase(h.getCaseId()),
                lookups.proceeding(h.getProceedingId()), next.get(h.getId()), today));
    }

    private static Pageable unsorted(Pageable pageable) {
        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
    }

    private static String numberOf(ProceedingSummary proceeding) {
        return proceeding.courtCaseNumber() + "/" + proceeding.courtCaseYear();
    }

    private static String timeSuffix(LocalTime time) {
        return time == null ? "" : " " + time.format(TIME_FORMAT);
    }

    /** Reads cases, proceedings and courts once per answer; a page of hearings shares a few of each. */
    private final class Lookups {

        private final Map<UUID, CaseSummary> legalCases = new HashMap<>();
        private final Map<UUID, ProceedingSummary> proceedingSummaries = new HashMap<>();
        private final Map<UUID, Court> courtRecords = new HashMap<>();
        private final Map<UUID, String> memberNames = new HashMap<>();
        private Map<UUID, AssigneeRequests.Open> openRequests;

        String memberName(UUID id) {
            return id == null ? null : memberNames.computeIfAbsent(id,
                    key -> users.find(key).map(UserDirectory.UserSummary::displayName).orElse(null));
        }

        CaseSummary legalCase(UUID id) {
            return legalCases.computeIfAbsent(id, key -> cases.find(key).orElseThrow(() -> new NotFoundException("case")));
        }

        ProceedingSummary proceeding(UUID id) {
            return proceedingSummaries.computeIfAbsent(id, HearingService.this::proceeding);
        }

        UUID nextOf(UUID id) {
            return hearings.findByAdjournedFromId(id).map(Hearing::getId).orElse(null);
        }

        HearingRequests.Response respond(Hearing hearing, LocalDate today) {
            return respond(hearing, legalCase(hearing.getCaseId()), proceeding(hearing.getProceedingId()),
                    nextOf(hearing.getId()), today);
        }

        HearingRequests.Response respond(Hearing hearing, CaseSummary legalCase, ProceedingSummary proceeding,
                UUID nextHearingId, LocalDate today) {
            Court court = courtRecords.computeIfAbsent(proceeding.courtId(),
                    key -> courts.find(key).orElseThrow(() -> new NotFoundException("court")));
            if (openRequests == null) {
                openRequests = requests.allOpen();
            }
            AssigneeRequests.Open open = openRequests.get(hearing.getId());
            return HearingRequests.Response.of(hearing, legalCase, proceeding, court, nextHearingId, today,
                    memberName(hearing.getResponsibleMemberId()),
                    open == null ? null : memberName(open.memberId()));
        }
    }
}
