package io.github.gurmilansdev.bankingsim.audit;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

/**
 * Something that happened and must leave a trace (ADR-0012): who, what, on what, with what outcome.
 * When, the request, its address and the actor's roles are added by the audit log itself.
 *
 * <p>The details are identifiers and facts of the action (an amount, a reason), never personal data:
 * no name, no email, no password, no token.
 *
 * @param actorUserId who did it; null for an anonymous request or a system action
 * @param action a stable upper-case name, such as {@code TRANSFER_POSTED}
 * @param targetType the kind of resource, such as {@code TRANSFER}; null when there is none
 * @param targetId the identifier of the resource, as text
 */
public record AuditEvent(@Nullable UUID actorUserId, String action, @Nullable String targetType,
        @Nullable String targetId, Outcome outcome, Map<String, Object> details) {

    private static final Pattern ACTION = Pattern.compile("[A-Z][A-Z0-9_]{1,63}");

    public enum Outcome {
        SUCCESS, FAILURE
    }

    public AuditEvent {
        Objects.requireNonNull(outcome, "outcome");
        if (!ACTION.matcher(action).matches()) {
            throw new IllegalArgumentException("Not an audit action name: " + action);
        }
        details = Map.copyOf(details);
    }

    public static AuditEvent success(@Nullable UUID actorUserId, String action, @Nullable String targetType,
            @Nullable Object targetId) {
        return new AuditEvent(actorUserId, action, targetType, text(targetId), Outcome.SUCCESS, Map.of());
    }

    public static AuditEvent failure(@Nullable UUID actorUserId, String action, @Nullable String targetType,
            @Nullable Object targetId) {
        return new AuditEvent(actorUserId, action, targetType, text(targetId), Outcome.FAILURE, Map.of());
    }

    /** The same event with these details. */
    public AuditEvent with(Map<String, Object> details) {
        return new AuditEvent(actorUserId, action, targetType, targetId, outcome, details);
    }

    private static @Nullable String text(@Nullable Object value) {
        return value == null ? null : value.toString();
    }
}
