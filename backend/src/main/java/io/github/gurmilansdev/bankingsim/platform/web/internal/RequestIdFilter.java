package io.github.gurmilansdev.bankingsim.platform.web.internal;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gives every request an identifier (API specification §3, architecture §12.1): the client's
 * {@code X-Request-Id} when it is valid, a new random UUID otherwise. The identifier is returned in
 * the response header and put in the logging context (MDC) for the whole request.
 *
 * <p>The header is set before the rest of the chain runs, so it is present on every response,
 * including errors and responses written by other filters. An invalid value is never used, not
 * even in a log line: it could be a log injection attempt.
 */
final class RequestIdFilter extends OncePerRequestFilter {

    static final String HEADER = "X-Request-Id";

    static final String MDC_KEY = "requestId";

    /** Keeps the identifier for later dispatches of the same request, such as the ERROR dispatch. */
    static final String ATTRIBUTE = RequestIdFilter.class.getName() + ".requestId";

    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = resolve(request);
        request.setAttribute(ATTRIBUTE, requestId);
        response.setHeader(HEADER, requestId);

        // Only this key, and the value it had before: other components may own other MDC entries,
        // and a pooled thread must not carry this request's identifier into the next one.
        String previous = MDC.get(MDC_KEY);
        MDC.put(MDC_KEY, requestId);
        try {
            chain.doFilter(request, response);
        }
        finally {
            if (previous == null) {
                MDC.remove(MDC_KEY);
            }
            else {
                MDC.put(MDC_KEY, previous);
            }
        }
    }

    /**
     * Also runs for the ERROR dispatch, which the servlet container performs after the REQUEST
     * dispatch has returned (to render {@code /error}): the error response and its logs keep the
     * identifier chosen for the request.
     */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    private static String resolve(HttpServletRequest request) {
        if (request.getAttribute(ATTRIBUTE) instanceof String alreadyChosen) {
            return alreadyChosen;
        }
        String header = request.getHeader(HEADER);
        return (header != null && VALID.matcher(header).matches()) ? header : UUID.randomUUID().toString();
    }
}
