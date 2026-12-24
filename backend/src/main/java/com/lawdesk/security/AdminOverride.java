package com.lawdesk.security;

import java.util.UUID;

/**
 * The administrator's override of the ordinary rules (LD-076). A request made in administrator mode by a holder of the
 * right to manage roles ({@code X-Admin-Mode}) may pass the rules that bind other users: membership of a case, the read-only
 * state of a closed or archived case, the order of statuses. A request that changes anything must also carry the reason
 * ({@code X-Override-Reason}); the database logs every row such a request changes, before and after, with the reason.
 */
public final class AdminOverride {

    /** The actor and, for a request that changes data, the reason (null while only reading). */
    public record Active(UUID actor, String reason) {
    }

    private static final ThreadLocal<Active> CURRENT = new ThreadLocal<>();

    private AdminOverride() {
    }

    public static void begin(UUID actor, String reason) {
        CURRENT.set(new Active(actor, reason));
    }

    public static void end() {
        CURRENT.remove();
    }

    /** Runs {@code action} as an override for the length of the call unless the request already is one (a correction procedure). */
    public static <T> T run(UUID actor, String reason, java.util.function.Supplier<T> action) {
        if (active()) {
            return action.get();
        }
        begin(actor, reason);
        try {
            return action.get();
        } finally {
            end();
        }
    }

    /** True while the current request is an administrator's override. */
    public static boolean active() {
        return CURRENT.get() != null;
    }

    public static Active current() {
        return CURRENT.get();
    }
}
