package io.github.gurmilansdev.bankingsim.identity.application;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;

import org.jspecify.annotations.Nullable;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Password hashing with Argon2id behind a {@link DelegatingPasswordEncoder}, so every stored hash
 * starts with {@code {argon2}} and the algorithm can change later without invalidating old hashes.
 *
 * <p>Argon2 is slow and memory hungry on purpose. A {@link Semaphore} bounds the hashes computed at
 * the same time; when it is exhausted the caller gets "busy" at once instead of queueing (ADR-0008).
 * A semaphore, not a {@code synchronized} block: on Java 21 a virtual thread blocked inside
 * {@code synchronized} would pin its carrier thread.
 */
@Component
class PasswordHashing {

    enum Verification {
        MATCH, MISMATCH, BUSY
    }

    private final PasswordEncoder encoder;

    private final Semaphore permits;

    // Verified when the email is unknown, so the response time does not reveal whether it exists.
    private final String dummyHash;

    PasswordHashing(IdentityProperties properties) {
        IdentityProperties.Argon2 argon2 = properties.argon2();
        this.encoder = new DelegatingPasswordEncoder("argon2", Map.of("argon2",
                new Argon2PasswordEncoder(16, 32, argon2.parallelism(), argon2.memoryKib(), argon2.iterations())));
        this.permits = new Semaphore(properties.maxConcurrentHashes());
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    /** The hash of the password, or empty if too many hashes are being computed. */
    Optional<String> hash(String password) {
        if (!permits.tryAcquire()) {
            return Optional.empty();
        }
        try {
            return Optional.of(encoder.encode(password));
        }
        finally {
            permits.release();
        }
    }

    /** Compares in about the same time whether the user exists ({@code storedHash} null) or not. */
    Verification verify(String password, @Nullable String storedHash) {
        if (!permits.tryAcquire()) {
            return Verification.BUSY;
        }
        try {
            boolean matches = encoder.matches(password, storedHash != null ? storedHash : dummyHash);
            return (matches && storedHash != null) ? Verification.MATCH : Verification.MISMATCH;
        }
        finally {
            permits.release();
        }
    }
}
