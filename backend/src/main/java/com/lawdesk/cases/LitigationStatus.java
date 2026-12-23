package com.lawdesk.cases;

/**
 * The procedural position of a case: where the proceedings stand, as the legal department follows them (LD-075).
 * It sits beside the lifecycle status ({@link CaseStatus}) and changes freely; it carries no legal rule.
 */
public enum LitigationStatus {
    IN_PROGRESS,
    ADJOURNED,
    RESERVED_FOR_JUDGMENT,
    JUDGMENT_ISSUED,
    AWAITING_NOTIFICATION,
    AWAITING_DOCUMENTS,
    AWAITING_MEMO,
    AWAITING_EXPERT_REPORT,
    REFERRED_TO_EXPERT,
    STAYED;

    /** The names as a validation pattern; {@code CaseTypeTest} keeps it equal to the values above. */
    static final String PATTERN = "IN_PROGRESS|ADJOURNED|RESERVED_FOR_JUDGMENT|JUDGMENT_ISSUED|AWAITING_NOTIFICATION"
            + "|AWAITING_DOCUMENTS|AWAITING_MEMO|AWAITING_EXPERT_REPORT|REFERRED_TO_EXPERT|STAYED";
}
