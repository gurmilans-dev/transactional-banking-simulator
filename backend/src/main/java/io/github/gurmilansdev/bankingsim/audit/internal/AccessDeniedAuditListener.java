package io.github.gurmilansdev.bankingsim.audit.internal;

import java.util.Map;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.audit.AuditEvent;
import io.github.gurmilansdev.bankingsim.audit.AuditLog;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.event.AuthorizationDeniedEvent;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Records the requests the security chain refuses (ADR-0012, point 4): no token on a protected
 * endpoint, or a role the caller does not hold. The entry is written in a transaction of its own:
 * no business transaction exists yet when the chain refuses.
 *
 * <p>A request with an expired or malformed token is rejected earlier, by the authentication filter,
 * and is not recorded here: the single-page application gets one such answer every ten minutes per
 * client by design, and renews.
 */
@Component
class AccessDeniedAuditListener {

    private static final int PATH_LIMIT = 200;

    private final AuditLog audit;

    AccessDeniedAuditListener(AuditLog audit) {
        this.audit = audit;
    }

    @EventListener
    void onDenied(AuthorizationDeniedEvent<?> event) {
        Authentication authentication = event.getAuthentication().get();
        boolean anonymous = authentication == null || authentication instanceof AnonymousAuthenticationToken;
        HttpServletRequest request = currentRequest();
        // The path without the query string, which may carry data; the method tells what was attempted.
        Map<String, Object> details = request == null ? Map.of()
                : Map.of("method", request.getMethod(), "path", truncated(request.getRequestURI()));
        audit.recordOnItsOwn(AuditEvent
                .failure(anonymous ? null : userId(authentication), anonymous ? "ACCESS_UNAUTHENTICATED" : "ACCESS_DENIED",
                        "ENDPOINT", null)
                .with(details));
    }

    private static @Nullable UUID userId(Authentication authentication) {
        try {
            return UUID.fromString(authentication.getName());
        }
        catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static @Nullable HttpServletRequest currentRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest() : null;
    }

    private static String truncated(String path) {
        return path.length() <= PATH_LIMIT ? path : path.substring(0, PATH_LIMIT);
    }
}
