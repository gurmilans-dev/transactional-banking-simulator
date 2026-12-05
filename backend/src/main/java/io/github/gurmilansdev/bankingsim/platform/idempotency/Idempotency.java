package io.github.gurmilansdev.bankingsim.platform.idempotency;

import java.util.UUID;
import java.util.function.Supplier;

import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * Idempotent execution with a saved response (API specification §8, domain model §10, ADR-0006).
 *
 * <p>In one transaction: the advisory lock of (user, key), so identical requests queue up on the key
 * and not on the accounts; then either the saved response of an earlier success, or the operation
 * and the record of its response. A failure rolls everything back, key included: retrying with the
 * same key runs the operation again.
 */
public interface Idempotency {

    /**
     * Runs {@code execution} unless this user already ran this key successfully.
     *
     * @param operation a stable name, such as {@code transfers.create}
     * @param request the validated request: its canonical form is the fingerprint compared on replay
     * @param execution the use case, run inside the transaction; it returns the response to save
     * @return the response to send: the new one, or the saved one with {@link Response#replayed()}
     * @throws ApplicationException {@code IDEMPOTENCY_KEY_REUSED} for the same key with another
     *         request, {@code IDEMPOTENCY_IN_PROGRESS} if the identical request holds the key too long
     */
    Response execute(UUID userId, String key, String operation, Object request, Supplier<Response> execution);

    /** Serializes {@code body} once: the same bytes are sent now and on every replay. */
    Response response(int status, @Nullable String location, Object body, String resourceType, UUID resourceId);

    /** The outcome of a key of this user, for {@code GET /idempotency-keys/{key}} (specification §8.3). */
    Outcome outcome(UUID userId, String key);

    /** A response as sent: status, Location, exact body. */
    record Response(int status, @Nullable String location, String body, boolean replayed,
            @Nullable String resourceType, @Nullable UUID resourceId) {

        /** The HTTP response: always the saved bytes, never a new serialization (INV-21). */
        public ResponseEntity<String> toEntity() {
            ResponseEntity.BodyBuilder builder = ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON);
            if (location != null) {
                builder.header(HttpHeaders.LOCATION, location);
            }
            if (replayed) {
                builder.header("Idempotent-Replayed", "true");
            }
            return builder.body(body);
        }
    }

    sealed interface Outcome {

        record Completed(String operation, String completedAt, Response response) implements Outcome {
        }

        record InProgress() implements Outcome {
        }

        record NotFound() implements Outcome {
        }
    }

    /** The key of a request, validated: 16 to 64 letters, digits, dashes and underscores. */
    static String requireKey(@Nullable String header) {
        if (header == null || !header.matches("[A-Za-z0-9_-]{16,64}")) {
            throw new ApplicationException(ErrorCode.IDEMPOTENCY_KEY_MISSING,
                    "Idempotency-Key is required: 16 to 64 letters, digits, '-' or '_'.");
        }
        return header;
    }
}
