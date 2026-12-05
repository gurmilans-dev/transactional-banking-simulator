package io.github.gurmilansdev.bankingsim.platform.web.internal;

import java.net.URI;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;

/**
 * Builds the error body of the API (specification §7): RFC 9457 Problem Details with the
 * application {@code code}, the {@code requestId} of the request and a {@code timestamp}.
 * Every error response of the application goes through here.
 */
@Component
public class ProblemDetails {

    // ISO 8601 in UTC with exactly three decimals (API specification §1), unlike Instant.toString().
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private final Clock clock;

    ProblemDetails(Clock clock) {
        this.clock = clock;
    }

    public ProblemDetail create(ErrorCode code, @Nullable String detail, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(code.status()), detail);
        problem.setType(code.type());
        problem.setTitle(code.title());
        problem.setInstance(instance(request));
        problem.setProperty("code", code.name());
        problem.setProperty("requestId", requestId(request));
        problem.setProperty("timestamp", TIMESTAMP.format(clock.instant()));
        return problem;
    }

    private static @Nullable String requestId(HttpServletRequest request) {
        return (request.getAttribute(RequestIdFilter.ATTRIBUTE) instanceof String requestId)
                ? requestId : MDC.get(RequestIdFilter.MDC_KEY);
    }

    /** The path of the original request: in an ERROR dispatch the request URI is the error page. */
    private static @Nullable URI instance(HttpServletRequest request) {
        Object original = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        String path = (original instanceof String errorPath) ? errorPath : request.getRequestURI();
        try {
            return URI.create(path);
        }
        catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
