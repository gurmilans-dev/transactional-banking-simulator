package io.github.gurmilansdev.bankingsim.platform.security;

import java.util.Set;
import java.util.UUID;

/**
 * The authenticated user of the current request, as the access token describes it. Controllers
 * receive it as a method parameter: other modules know the user without depending on Spring Security.
 *
 * @param securityVersion the user's security version when the token was issued (claim {@code av})
 */
public record CurrentUser(UUID id, Set<Role> roles, long securityVersion) {

    public CurrentUser {
        roles = Set.copyOf(roles);
    }

    public boolean hasRole(Role role) {
        return roles.contains(role);
    }
}
