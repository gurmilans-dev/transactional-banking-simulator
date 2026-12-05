package io.github.gurmilansdev.bankingsim.platform.outbox.internal;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Outbox settings, {@code bankingsim.outbox.*} (ADR-0007, DI-21).
 *
 * @param pollingEnabled whether the scheduled worker runs; the tests switch it off and call the worker
 * @param pollingInterval pause between two runs of the worker: the delivery latency when idle
 * @param maxAttempts failed attempts after which a delivery is {@code DEAD} and no longer retried
 * @param maxBackoff upper bound of the growing wait between attempts
 * @param batchSize deliveries completed in one run before yielding, so one run cannot go on for ever
 * @param lockTimeout how long a statement of a delivery waits for a lock before the delivery fails
 * @param statementTimeout how long a single statement of a delivery may run
 */
@ConfigurationProperties("bankingsim.outbox")
record OutboxProperties(@DefaultValue("true") boolean pollingEnabled, @DefaultValue("1s") Duration pollingInterval,
        @DefaultValue("10") int maxAttempts, @DefaultValue("5m") Duration maxBackoff,
        @DefaultValue("500") int batchSize, @DefaultValue("5s") Duration lockTimeout,
        @DefaultValue("30s") Duration statementTimeout) {

    /** 2, 4, 8… seconds after the first, second, third failure, up to the bound. */
    Duration backoffAfter(int failedAttempts) {
        long seconds = 1L << Math.min(failedAttempts, 20);
        Duration wait = Duration.ofSeconds(seconds);
        return wait.compareTo(maxBackoff) > 0 ? maxBackoff : wait;
    }
}
