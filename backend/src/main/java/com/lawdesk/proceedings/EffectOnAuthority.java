package com.lawdesk.proceedings;

/**
 * What a judgment means for the authority in that stage (LD-076): wholly for it, wholly against it, or partly against it.
 * A judgment wholly or partly against the authority enters the post-judgment record, whatever its outcome (dismissal,
 * inadmissibility, no jurisdiction, …).
 */
public enum EffectOnAuthority {
    FULLY_FOR,
    FULLY_AGAINST,
    PARTLY_AGAINST
}
