package io.github.gurmilansdev.bankingsim.platform.web.internal;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * One log line per request, when it ends: method, path, status and duration. Runs inside
 * {@link RequestIdFilter}, so the line carries the request identifier from the MDC.
 *
 * <p>Deliberately left out (architecture §12.1): the query string, headers, cookies and bodies,
 * which may carry tokens, passwords or personal data. The values are also key-value pairs, which
 * the JSON format writes as separate fields.
 */
final class RequestLoggingFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RequestLoggingFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Monotonic: unaffected by changes of the wall clock, unlike Clock or System.currentTimeMillis().
        long start = System.nanoTime();
        Throwable failure = null;
        try {
            chain.doFilter(request, response);
        }
        catch (IOException | ServletException | RuntimeException | Error ex) {
            failure = ex;
            throw ex;
        }
        finally {
            long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            // An exception that escapes the chain becomes a 500 in the container, unless the
            // response was already committed with another status.
            int status = (failure != null && !response.isCommitted()) ? 500 : response.getStatus();
            String method = request.getMethod();
            String path = request.getRequestURI(); // never includes the query string

            LoggingEventBuilder line = log.atInfo()
                .addKeyValue("httpMethod", method)
                .addKeyValue("path", path)
                .addKeyValue("status", status)
                .addKeyValue("durationMs", durationMs);
            if (failure != null) {
                line = line.addKeyValue("errorType", failure.getClass().getName());
            }
            line.log("{} {} -> {} ({} ms)", method, path, status, durationMs);
        }
    }
}
