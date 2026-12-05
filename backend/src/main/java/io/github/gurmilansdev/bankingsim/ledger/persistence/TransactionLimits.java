package io.github.gurmilansdev.bankingsim.ledger.persistence;

import java.time.Duration;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;

/**
 * Bounds the waits of the current transaction (architecture §10.3), with PostgreSQL settings that
 * last until the end of the transaction ({@code set_config(…, true)} is {@code SET LOCAL}):
 * <ul>
 *   <li>{@code lock_timeout}: a lock not obtained in time fails with SQLState 55P03;</li>
 *   <li>{@code statement_timeout}: a statement running longer fails with SQLState 57014.</li>
 * </ul>
 * Both abort the transaction, so nothing of it is committed.
 *
 * <p>{@code transaction_timeout} (PostgreSQL 17+) is not used: on expiry it terminates the whole
 * session, a pooled connection, rather than failing the transaction. {@code @Transactional(timeout)}
 * is not used either: Spring applies it to each JDBC statement, not to the transaction as a whole.
 */
@Component
public class TransactionLimits {

    private final EntityManager entityManager;

    TransactionLimits(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** Must be called inside the transaction it limits, before the first lock. */
    public void apply(Duration lockTimeout, Duration statementTimeout) {
        entityManager.createNativeQuery("SELECT set_config('lock_timeout', :lock, true), "
                        + "set_config('statement_timeout', :statement, true)")
                .setParameter("lock", lockTimeout.toMillis() + "ms")
                .setParameter("statement", statementTimeout.toMillis() + "ms")
                .getSingleResult();
    }

    /**
     * Serializes, until the end of the transaction, the callers that pass the same key: a
     * transaction-level advisory lock, for rules on sets of rows (RC-08). Collisions between
     * different keys only cause an extra wait.
     */
    public void lockKey(String key) {
        entityManager.createNativeQuery("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .setParameter("key", key)
                .getSingleResult();
    }
}
