package io.github.gurmilansdev.bankingsim.platform.security.internal;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.platform.security.CurrentUser;
import io.github.gurmilansdev.bankingsim.platform.security.Role;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * The {@link CurrentUser} of the request, read from the authentication that the resource server put
 * in the {@code SecurityContextHolder} (a {@code ThreadLocal}): identity, roles and security version
 * all come from the validated access token, never from the request.
 */
final class CurrentUsers {

    private CurrentUsers() {
    }

    static CurrentUser fromSecurityContext() {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token)) {
            throw new InsufficientAuthenticationException("No access token");
        }
        Jwt jwt = token.getToken();
        Set<Role> roles = EnumSet.noneOf(Role.class);
        for (String role : jwt.getClaimAsStringList(JwtConfiguration.ROLES)) {
            roles.add(Role.valueOf(role));
        }
        Number securityVersion = (Number) jwt.getClaims().get(JwtConfiguration.SECURITY_VERSION);
        return new CurrentUser(UUID.fromString(jwt.getSubject()), roles, securityVersion.longValue());
    }
}
