package io.github.gurmilansdev.bankingsim.platform.security;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;

/**
 * Issues access tokens with the profile of ADR-0008: RS256, {@code typ: at+jwt}, {@code kid},
 * fixed issuer and audience, {@code sub}, {@code iat}, {@code exp}, {@code jti}, {@code roles}
 * and {@code av}. The holder of the token never interprets it.
 */
public interface AccessTokens {

    Issued issue(UUID userId, Set<Role> roles, long securityVersion);

    /** A signed access token and how long it lasts. */
    record Issued(String value, Duration expiresIn) {
    }
}
