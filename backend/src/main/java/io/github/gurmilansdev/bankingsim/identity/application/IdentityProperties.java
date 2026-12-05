package io.github.gurmilansdev.bankingsim.identity.application;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Identity settings, {@code bankingsim.identity.*}.
 *
 * @param maxConcurrentHashes password hashes computed at the same time; beyond, 503 at once (ADR-0008)
 * @param refreshTokenTtl inactivity expiry of a refresh token
 * @param sessionTtl absolute expiry of a session family
 * @param maxFailedLogins consecutive failed logins that lock the sign-in (FR-ID-06)
 * @param lockout how long the sign-in stays locked
 * @param refreshReuseTolerance how long a consumed refresh token is a collision between tabs and not
 *        a reuse (ADR-0008, DI-18)
 */
@ConfigurationProperties("bankingsim.identity")
record IdentityProperties(@DefaultValue Argon2 argon2, @DefaultValue("4") int maxConcurrentHashes,
        @DefaultValue("7d") Duration refreshTokenTtl, @DefaultValue("30d") Duration sessionTtl,
        @DefaultValue("5") int maxFailedLogins, @DefaultValue("15m") Duration lockout,
        @DefaultValue("10s") Duration refreshReuseTolerance) {

    /** Argon2id parameters; the defaults follow the OWASP recommendation (19 MiB, 2 iterations, 1 lane). */
    record Argon2(@DefaultValue("19456") int memoryKib, @DefaultValue("2") int iterations,
            @DefaultValue("1") int parallelism) {
    }
}
