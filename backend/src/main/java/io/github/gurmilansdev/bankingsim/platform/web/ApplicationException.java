package io.github.gurmilansdev.bankingsim.platform.web;

import java.time.Duration;

import org.jspecify.annotations.Nullable;

/**
 * An error with a stable application code, turned by the platform into a Problem Details response
 * (API specification §7) with the code's HTTP status.
 *
 * <p>The message becomes the {@code detail} of the response: it is read by developers, so it must
 * never contain confidential data or internal details.
 */
public class ApplicationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final ErrorCode code;

    private final @Nullable Duration retryAfter;

    public ApplicationException(ErrorCode code, String detail) {
        this(code, detail, null);
    }

    /** With a {@code Retry-After} other than the default second, such as the rest of a lockout. */
    public ApplicationException(ErrorCode code, String detail, @Nullable Duration retryAfter) {
        super(detail);
        this.code = code;
        this.retryAfter = retryAfter;
    }

    public ErrorCode code() {
        return code;
    }

    public @Nullable Duration retryAfter() {
        return retryAfter;
    }
}
