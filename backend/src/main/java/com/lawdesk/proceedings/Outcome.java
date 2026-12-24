package com.lawdesk.proceedings;

/** The outcome of a judgment, from the client's point of view (LD-022). */
public enum Outcome {
    IN_FAVOUR,
    AGAINST,
    PARTIAL,
    DISMISSED,
    /** عدم قبول (LD-076): a result of its own, apart from dismissal. */
    INADMISSIBLE,
    /** عدم اختصاص (LD-076). */
    NO_JURISDICTION,
    OTHER
}
