package io.github.gurmilansdev.bankingsim.platform.web.internal;

import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Turns every exception that reaches Spring MVC into the API error format (specification §7).
 * The rejections of the security filters come here too, through the handler exception resolver.
 *
 * <p>Nothing internal reaches the client: unexpected errors become {@code 500 INTERNAL_ERROR}
 * without detail, and are logged here, inside the request, so the log line carries its identifier.
 */
@RestControllerAdvice
class ProblemDetailsHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ProblemDetailsHandler.class);

    private static final Pattern CAMEL_CASE_BOUNDARY = Pattern.compile("([a-z0-9])([A-Z])");

    private final ProblemDetails problems;

    ProblemDetailsHandler(ProblemDetails problems) {
        this.problems = problems;
    }

    @ExceptionHandler(ApplicationException.class)
    ResponseEntity<ProblemDetail> application(ApplicationException ex, HttpServletRequest request) {
        HttpHeaders headers = new HttpHeaders();
        Duration retryAfter = ex.retryAfter();
        if (retryAfter != null) {
            // Whole seconds, rounded up: retrying a moment early would find the lock still there.
            long seconds = Math.ceilDiv(retryAfter.toMillis(), 1000L);
            headers.set(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, seconds)));
        }
        return respond(ex.code(), ex.getMessage(), headers, request);
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ProblemDetail> unauthenticated(AuthenticationException ex, HttpServletRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return respond(ErrorCode.UNAUTHENTICATED, null, headers, request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ProblemDetail> accessDenied(AccessDeniedException ex, HttpServletRequest request) {
        return respond(ErrorCode.ACCESS_DENIED, null, new HttpHeaders(), request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception ex, HttpServletRequest request) {
        if (noConnectionFromThePool(ex)) {
            // Architecture §10.3: no connection within the pool's timeout is 503 with Retry-After, not a
            // defect. Nothing was done, so the client may send the request again (a transfer with the
            // same key). Found by the M10 load test, where it came out as 500.
            log.atWarn().addKeyValue("error", ex.getClass().getSimpleName())
                    .log("No database connection within the pool's timeout: 503");
            return respond(ErrorCode.SERVICE_UNAVAILABLE, "The service is busy. Retry shortly.", new HttpHeaders(),
                    request);
        }
        log.error("Unexpected error", ex);
        return respond(ErrorCode.INTERNAL_ERROR, null, new HttpHeaders(), request);
    }

    /**
     * HikariCP signals its connection timeout with {@link SQLTransientConnectionException}; Spring wraps it
     * differently depending on where the connection was asked for (a JPA transaction, JDBC), so the
     * whole cause chain is searched. A database that refuses connections is something else (SQLState
     * 08…, not this class) and stays a 500.
     */
    private static boolean noConnectionFromThePool(Throwable ex) {
        return causedBy(ex, SQLTransientConnectionException.class);
    }

    private static boolean causedBy(Throwable ex, Class<? extends Throwable> type) {
        // Bounded: a cause chain can be circular.
        Throwable cause = ex;
        for (int depth = 0; cause != null && depth < 20; depth++, cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = problems.create(ErrorCode.VALIDATION_FAILED, null, servletRequest(request));
        problem.setProperty("errors", fieldErrors(ex.getBindingResult()));
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.status()).headers(headers).body(problem);
    }

    /** Every other exception handled by Spring MVC: its status chooses a generic code. */
    @Override
    protected @Nullable ResponseEntity<Object> handleExceptionInternal(Exception ex, @Nullable Object body,
            HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        ErrorCode code = switch (ex) {
            // A chunked body that went over the limit while being read (RequestSizeLimitFilter).
            case HttpMessageNotReadableException unreadable when causedBy(unreadable,
                    RequestSizeLimitFilter.BodyTooLargeException.class) -> ErrorCode.PAYLOAD_TOO_LARGE;
            // Specification §7.1: wrong content type is a malformed request, 400 rather than 415.
            case HttpMessageNotReadableException unreadable -> ErrorCode.MALFORMED_REQUEST;
            case HttpMediaTypeNotSupportedException unsupported -> ErrorCode.MALFORMED_REQUEST;
            case NoResourceFoundException notFound -> ErrorCode.RESOURCE_NOT_FOUND;
            default -> ErrorCode.forStatus(statusCode.value());
        };
        if (code == ErrorCode.INTERNAL_ERROR) {
            log.error("Unexpected error in Spring MVC", ex);
        }
        ProblemDetail problem = problems.create(code, null, servletRequest(request));
        return ResponseEntity.status(code.status()).headers(withRetryAfter(code, headers)).body(problem);
    }

    private ResponseEntity<ProblemDetail> respond(ErrorCode code, @Nullable String detail, HttpHeaders headers,
            HttpServletRequest request) {
        return ResponseEntity.status(code.status()).headers(withRetryAfter(code, headers))
                .body(problems.create(code, detail, request));
    }

    /** API specification §3: 429 and 503 tell the client how many seconds to wait before retrying. */
    private static HttpHeaders withRetryAfter(ErrorCode code, HttpHeaders headers) {
        if ((code.status() == 429 || code.status() == 503) && !headers.containsHeader(HttpHeaders.RETRY_AFTER)) {
            HttpHeaders copy = new HttpHeaders();
            copy.putAll(headers);
            copy.set(HttpHeaders.RETRY_AFTER, "1");
            return copy;
        }
        return headers;
    }

    private static HttpServletRequest servletRequest(WebRequest request) {
        return ((NativeWebRequest) request).getNativeRequest(HttpServletRequest.class);
    }

    /** One entry per invalid field: {@code field}, a stable {@code code}, and a developer message. */
    private static List<Map<String, @Nullable String>> fieldErrors(BindingResult result) {
        List<Map<String, @Nullable String>> errors = new ArrayList<>();
        for (FieldError error : result.getFieldErrors()) {
            errors.add(Map.of("field", error.getField(), "code", code(error), "message", message(error)));
        }
        for (ObjectError error : result.getGlobalErrors()) {
            errors.add(Map.of("field", error.getObjectName(), "code", code(error), "message", message(error)));
        }
        return errors;
    }

    /** {@code NotBlank} becomes {@code NOT_BLANK}: the constraint, never the rejected value. */
    private static String code(ObjectError error) {
        String constraint = (error.getCode() != null) ? error.getCode() : "Invalid";
        return CAMEL_CASE_BOUNDARY.matcher(constraint).replaceAll("$1_$2").toUpperCase(Locale.ROOT);
    }

    private static String message(ObjectError error) {
        return (error.getDefaultMessage() != null) ? error.getDefaultMessage() : "Invalid value.";
    }
}
