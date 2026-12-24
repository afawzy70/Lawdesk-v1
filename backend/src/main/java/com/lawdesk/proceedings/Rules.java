package com.lawdesk.proceedings;

/**
 * Stable codes of the judicial rules, answered with 422 and {@code rule} (docs/delivery/PHASE-4-ACCEPTANCE.md).
 * Clients may rely on them; never rename one.
 */
final class Rules {

    // LD-061 post-judgment record
    static final String OUTCOME_NOT_COVERED = "OUTCOME_NOT_COVERED";
    static final String STAGE_NOT_COVERED = "STAGE_NOT_COVERED";
    static final String JUDGMENT_ALREADY_FINAL = "JUDGMENT_ALREADY_FINAL";
    static final String JUDGMENT_R6_MANAGED = "JUDGMENT_R6_MANAGED";
    static final String NOT_AN_UNLISTED_OPPONENT = "NOT_AN_UNLISTED_OPPONENT";
    static final String NO_FURTHER_APPEAL_LEVEL = "NO_FURTHER_APPEAL_LEVEL";
    static final String PERIOD_STARTS_BEFORE_JUDGMENT = "PERIOD_STARTS_BEFORE_JUDGMENT";
    static final String START_BASIS_MISMATCH = "START_BASIS_MISMATCH";
    static final String CASE_READ_ONLY = "CASE_READ_ONLY";
    // LD-062 appeal decisions and filings
    static final String DECISION_DETAILS_REQUIRED = "DECISION_DETAILS_REQUIRED";
    static final String DECISION_BEFORE_JUDGMENT = "DECISION_BEFORE_JUDGMENT";
    static final String APPEAL_ALREADY_FILED = "APPEAL_ALREADY_FILED";
    static final String NON_APPEAL_RECORDED = "NON_APPEAL_RECORDED";
    static final String NOT_A_LINKABLE_PROCEEDING = "NOT_A_LINKABLE_PROCEEDING";
    static final String DOCUMENT_NOT_IN_CASE = "DOCUMENT_NOT_IN_CASE";
    static final String COURT_LEVEL_MISMATCH = "COURT_LEVEL_MISMATCH";
    static final String COURT_INACTIVE = "COURT_INACTIVE";
    static final String FIRST_INSTANCE_HAS_NO_PARENT = "FIRST_INSTANCE_HAS_NO_PARENT";
    static final String PARENT_PROCEEDING_REQUIRED = "PARENT_PROCEEDING_REQUIRED";
    static final String PARENT_PROCEEDING_OTHER_CASE = "PARENT_PROCEEDING_OTHER_CASE";
    static final String APPEAL_PARENT_NOT_FIRST_INSTANCE = "APPEAL_PARENT_NOT_FIRST_INSTANCE";
    static final String APPEAL_REQUIRES_FIRST_INSTANCE_JUDGMENT = "APPEAL_REQUIRES_FIRST_INSTANCE_JUDGMENT";
    static final String CASSATION_PARENT_NOT_APPEAL = "CASSATION_PARENT_NOT_APPEAL";
    static final String CASSATION_REQUIRES_APPEAL_JUDGMENT = "CASSATION_REQUIRES_APPEAL_JUDGMENT";
    static final String FILED_BEFORE_PARENT_JUDGMENT = "FILED_BEFORE_PARENT_JUDGMENT";
    static final String JUDGMENT_BEFORE_FILING = "JUDGMENT_BEFORE_FILING";
    /** QAD-024: a judgment date cannot move after the filing of an appeal or cassation that attacks it. */
    static final String JUDGMENT_AFTER_CHALLENGE_FILING = "JUDGMENT_AFTER_CHALLENGE_FILING";
    static final String SUSPENSION_REQUIRES_JUDGMENT = "SUSPENSION_REQUIRES_JUDGMENT";
    static final String DECISION_JUDGMENT_OTHER_CASE = "DECISION_JUDGMENT_OTHER_CASE";
    static final String DECISION_BEFORE_FILING = "DECISION_BEFORE_FILING";

    /** LD-076: the administrator's stage correction refuses a stage that other records hang on. */
    static final String STAGE_HAS_RECORDS = "STAGE_HAS_RECORDS";
    static final String UNRECORDED_START_NOT_ALLOWED = "UNRECORDED_START_NOT_ALLOWED";

    private Rules() {
    }
}
