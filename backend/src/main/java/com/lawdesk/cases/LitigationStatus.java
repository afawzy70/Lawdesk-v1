package com.lawdesk.cases;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The procedural status of a case (LD-075, extended by LD-076 with the approved status list): where the proceedings stand,
 * as the legal department follows them. It sits beside the lifecycle status ({@link CaseStatus}). The statuses, their
 * grouping in seven main statuses and the transitions between them are those of the approved list of case statuses
 * ("حالات القضايا"): 36 statuses and 88 transitions; the file's codes are kept as {@link #code()}. The list is a
 * workflow of the department, not a statement of law: no period or condition of the law is held here.
 */
public enum LitigationStatus {
    NEW("CS-01", Main.PRE_LITIGATION, false, false, false),
    ASSIGNED("CS-02", Main.PRE_LITIGATION, false, false, false),
    UNDER_STUDY("CS-03", Main.PRE_LITIGATION, false, false, false),
    SETTLEMENT_TALKS("CS-04", Main.PRE_LITIGATION, false, false, false),
    DRAFTING("CS-05", Main.FILING, false, false, false),
    AWAITING_FILING("CS-06", Main.FILING, false, false, true),
    FILED("CS-07", Main.FILING, false, true, false),
    AWAITING_SERVICE("CS-08", Main.FILING, false, true, true),
    ACTIVE("CS-09", Main.IN_COURT, false, true, false),
    ADJOURNED("CS-10", Main.IN_COURT, false, true, false),
    AWAITING_BRIEF("CS-11", Main.IN_COURT, false, true, true),
    AWAITING_DOCUMENTS("CS-12", Main.IN_COURT, false, true, true),
    REFERRED_TO_EXPERT("CS-13", Main.IN_COURT, false, true, false),
    AWAITING_EXPERT_REPORT("CS-14", Main.IN_COURT, false, true, true),
    REFERRED_TO_INVESTIGATION("CS-15", Main.IN_COURT, false, true, false),
    RESERVED_FOR_JUDGMENT("CS-16", Main.IN_COURT, false, true, false),
    JUDGMENT_POSTPONED("CS-17", Main.IN_COURT, false, true, false),
    REOPENED_FOR_PLEADING("CS-18", Main.IN_COURT, false, true, false),
    STAYED_PENDING("CS-19", Main.SUSPENDED, false, false, false),
    STAYED_BY_AGREEMENT("CS-20", Main.SUSPENDED, false, false, false),
    STAYED_AS_PENALTY("CS-21", Main.SUSPENDED, false, false, false),
    INTERRUPTED("CS-22", Main.SUSPENDED, false, false, false),
    STRUCK_OFF("CS-23", Main.SUSPENDED, false, false, false),
    TRANSFERRED("CS-24", Main.SUSPENDED, false, false, false),
    CONSOLIDATED("CS-25", Main.SUSPENDED, false, false, false),
    JUDGMENT_ISSUED("CS-26", Main.JUDGMENT, false, false, false),
    APPEAL_WINDOW("CS-27", Main.JUDGMENT, false, false, false),
    APPEALED("CS-28", Main.JUDGMENT, false, false, false),
    FINAL_JUDGMENT("CS-29", Main.JUDGMENT, false, false, false),
    UNDER_EXECUTION("CS-30", Main.EXECUTION, false, false, false),
    EXECUTED("CS-31", Main.EXECUTION, false, false, false),
    SETTLED("CS-32", Main.CLOSED, false, false, false),
    ABANDONED("CS-33", Main.CLOSED, false, false, false),
    DEEMED_VOID("CS-34", Main.CLOSED, false, false, false),
    LAPSED("CS-35", Main.CLOSED, false, false, false),
    ARCHIVED("CS-36", Main.CLOSED, true, false, false);

    /** The seven main statuses, used by reports and dashboards. */
    public enum Main {
        PRE_LITIGATION,
        FILING,
        IN_COURT,
        SUSPENDED,
        JUDGMENT,
        EXECUTION,
        CLOSED
    }

    private final String code;
    private final Main main;
    private final boolean last;
    private final boolean needsNextHearing;
    private final boolean waiting;

    LitigationStatus(String code, Main main, boolean last, boolean needsNextHearing, boolean waiting) {
        this.code = code;
        this.main = main;
        this.last = last;
        this.needsNextHearing = needsNextHearing;
        this.waiting = waiting;
    }

    /** The code of the approved list, for example {@code CS-09}. */
    public String code() {
        return code;
    }

    public Main main() {
        return main;
    }

    /** No transition leaves a final status; only an administrator, with a reason, may. */
    public boolean isFinal() {
        return last;
    }

    /** A status that cannot be recorded without the date of the next session. */
    public boolean needsNextHearing() {
        return needsNextHearing;
    }

    /**
     * The lifecycle status that follows from this status (owner decision, LD-076): before the lawsuit is open; filing, hearing,
     * judgment and appeal, and execution are active; suspended or transferred is suspended; the four ending statuses close the
     * case and the archive archives it. The lifecycle status is never set by hand for a case that has a status.
     */
    public CaseStatus lifecycle() {
        return switch (main) {
            case PRE_LITIGATION -> CaseStatus.OPEN;
            case FILING, IN_COURT, JUDGMENT, EXECUTION -> CaseStatus.ACTIVE;
            case SUSPENDED -> CaseStatus.SUSPENDED;
            case CLOSED -> this == ARCHIVED ? CaseStatus.ARCHIVED : CaseStatus.CLOSED;
        };
    }

    /** A status of waiting: it records who must act and by when. */
    public boolean isWaiting() {
        return waiting;
    }

    /** The statuses an ordinary change may lead to. */
    public List<LitigationStatus> next() {
        return TRANSITIONS.getOrDefault(this, List.of());
    }

    public boolean canChangeTo(LitigationStatus target) {
        return next().contains(target);
    }

    /** The approved transitions, one line per status: {@code FROM: TO, TO}. */
    private static final String TABLE = """
        LAPSED: ARCHIVED
        CONSOLIDATED: JUDGMENT_ISSUED, ARCHIVED
        DRAFTING: AWAITING_FILING
        AWAITING_SERVICE: ACTIVE, ADJOURNED, STRUCK_OFF
        UNDER_STUDY: SETTLEMENT_TALKS, DRAFTING, AWAITING_SERVICE, ACTIVE, ARCHIVED
        INTERRUPTED: ACTIVE, LAPSED
        ADJOURNED: ACTIVE, AWAITING_BRIEF, AWAITING_DOCUMENTS, RESERVED_FOR_JUDGMENT, STRUCK_OFF
        RESERVED_FOR_JUDGMENT: JUDGMENT_POSTPONED, REOPENED_FOR_PLEADING, JUDGMENT_ISSUED
        STRUCK_OFF: ACTIVE, DEEMED_VOID
        ACTIVE: AWAITING_SERVICE, ADJOURNED, AWAITING_BRIEF, AWAITING_DOCUMENTS, REFERRED_TO_EXPERT, REFERRED_TO_INVESTIGATION, RESERVED_FOR_JUDGMENT, STAYED_PENDING, STAYED_BY_AGREEMENT, STAYED_AS_PENALTY, INTERRUPTED, STRUCK_OFF, TRANSFERRED, CONSOLIDATED, SETTLED, ABANDONED
        APPEAL_WINDOW: APPEALED, FINAL_JUDGMENT
        DEEMED_VOID: ARCHIVED
        JUDGMENT_POSTPONED: REOPENED_FOR_PLEADING, JUDGMENT_ISSUED
        STAYED_PENDING: ACTIVE, LAPSED
        AWAITING_FILING: FILED
        ASSIGNED: UNDER_STUDY
        REFERRED_TO_INVESTIGATION: ACTIVE, ADJOURNED, RESERVED_FOR_JUDGMENT
        NEW: ASSIGNED, ARCHIVED
        UNDER_EXECUTION: EXECUTED
        AWAITING_BRIEF: ACTIVE, ADJOURNED, RESERVED_FOR_JUDGMENT
        REFERRED_TO_EXPERT: ACTIVE, AWAITING_EXPERT_REPORT
        STAYED_BY_AGREEMENT: ACTIVE, ABANDONED
        SETTLED: UNDER_EXECUTION, ARCHIVED
        SETTLEMENT_TALKS: DRAFTING, SETTLED
        APPEALED: DRAFTING, FILED
        AWAITING_EXPERT_REPORT: ACTIVE, ADJOURNED
        FINAL_JUDGMENT: UNDER_EXECUTION, ARCHIVED
        JUDGMENT_ISSUED: APPEAL_WINDOW, FINAL_JUDGMENT
        FILED: AWAITING_SERVICE, ACTIVE
        TRANSFERRED: FILED
        STAYED_AS_PENALTY: ACTIVE, DEEMED_VOID
        REOPENED_FOR_PLEADING: ACTIVE, AWAITING_BRIEF, REFERRED_TO_EXPERT, REFERRED_TO_INVESTIGATION
        AWAITING_DOCUMENTS: ACTIVE, ADJOURNED, RESERVED_FOR_JUDGMENT
        EXECUTED: ARCHIVED
        ABANDONED: ARCHIVED
""";

    private static final Map<LitigationStatus, List<LitigationStatus>> TRANSITIONS = new EnumMap<>(LitigationStatus.class);

    static {
        for (String line : TABLE.strip().split("\\n")) {
            String[] parts = line.strip().split(":");
            List<LitigationStatus> to = new ArrayList<>();
            Arrays.stream(parts[1].split(",")).map(String::strip).forEach(name -> to.add(valueOf(name)));
            TRANSITIONS.put(valueOf(parts[0].strip()), List.copyOf(to));
        }
    }

    /** The names as a validation pattern; {@code CaseTypeTest} keeps it equal to the values above. */
    static final String PATTERN = "NEW|ASSIGNED|UNDER_STUDY|SETTLEMENT_TALKS|DRAFTING|AWAITING_FILING|FILED|AWAITING_SERVICE|ACTIVE|ADJOURNED|AWAITING_BRIEF|AWAITING_DOCUMENTS|REFERRED_TO_EXPERT|AWAITING_EXPERT_REPORT|REFERRED_TO_INVESTIGATION|RESERVED_FOR_JUDGMENT|JUDGMENT_POSTPONED|REOPENED_FOR_PLEADING|STAYED_PENDING|STAYED_BY_AGREEMENT|STAYED_AS_PENALTY|INTERRUPTED|STRUCK_OFF|TRANSFERRED|CONSOLIDATED|JUDGMENT_ISSUED|APPEAL_WINDOW|APPEALED|FINAL_JUDGMENT|UNDER_EXECUTION|EXECUTED|SETTLED|ABANDONED|DEEMED_VOID|LAPSED|ARCHIVED";
}
