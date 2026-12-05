package io.github.gurmilansdev.bankingsim.identity.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class PasswordHashingTest {

    private static IdentityProperties properties(int maxConcurrentHashes) {
        return new IdentityProperties(new IdentityProperties.Argon2(1024, 1, 1), maxConcurrentHashes,
                Duration.ofDays(7), Duration.ofDays(30), 5, Duration.ofMinutes(15), Duration.ofSeconds(10));
    }

    @Test
    void hashesWithArgon2idAndVerifies() {
        PasswordHashing hashing = new PasswordHashing(properties(1));

        String hash = hashing.hash("a-long-test-passphrase").orElseThrow();

        assertThat(hash).startsWith("{argon2}$argon2id$v=19$m=1024,t=1,p=1$");
        assertThat(hashing.verify("a-long-test-passphrase", hash)).isEqualTo(PasswordHashing.Verification.MATCH);
        assertThat(hashing.verify("another-passphrase", hash)).isEqualTo(PasswordHashing.Verification.MISMATCH);
        assertThat(hashing.verify("a-long-test-passphrase", null)).isEqualTo(PasswordHashing.Verification.MISMATCH);
    }

    @Test
    void beyondTheLimitItAnswersBusyAtOnceInsteadOfQueueing() {
        // ADR-0008: when no permit is free, login and registration answer 503 immediately.
        PasswordHashing hashing = new PasswordHashing(properties(0));

        assertThat(hashing.hash("a-long-test-passphrase")).isEmpty();
        assertThat(hashing.verify("a-long-test-passphrase", null)).isEqualTo(PasswordHashing.Verification.BUSY);
    }
}
