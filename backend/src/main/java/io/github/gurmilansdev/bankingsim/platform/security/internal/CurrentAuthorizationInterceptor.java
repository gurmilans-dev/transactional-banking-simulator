package io.github.gurmilansdev.bankingsim.platform.security.internal;

import io.github.gurmilansdev.bankingsim.platform.security.CurrentUser;
import io.github.gurmilansdev.bankingsim.platform.security.RequiresCurrentAuthorization;
import io.github.gurmilansdev.bankingsim.platform.security.SecurityVersions;
import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Refuses a superseded access token on the sensitive endpoints (DI-19): the methods annotated with
 * {@link RequiresCurrentAuthorization} and everything under {@code /api/v1/ops/}. It runs after the
 * security chain has authenticated the request and before the controller method, so nothing of the
 * operation has started when the token is refused.
 */
final class CurrentAuthorizationInterceptor implements HandlerInterceptor {

    private static final String OPS_PREFIX = "/api/v1/ops/";

    private final SecurityVersions securityVersions;

    CurrentAuthorizationInterceptor(SecurityVersions securityVersions) {
        this.securityVersions = securityVersions;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method) || !isSensitive(request, method)) {
            return true;
        }
        CurrentUser user = CurrentUsers.fromSecurityContext();
        if (!securityVersions.isCurrent(user.id(), user.securityVersion())) {
            throw new ApplicationException(ErrorCode.ACCESS_TOKEN_OUTDATED,
                    "The access token was issued before a change of credentials or permissions. Sign in again.");
        }
        return true;
    }

    private static boolean isSensitive(HttpServletRequest request, HandlerMethod method) {
        return method.hasMethodAnnotation(RequiresCurrentAuthorization.class)
                || request.getRequestURI().startsWith(OPS_PREFIX);
    }
}
