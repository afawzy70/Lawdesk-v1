package com.lawdesk.cases;

import java.time.Instant;
import java.util.UUID;

/** A party that was on a case and left it (LD-066): the name and position it had then. */
public record FormerParty(UUID partyId, String name, String role, String side, Instant joinedAt, Instant leftAt, String leftReason) {
}
