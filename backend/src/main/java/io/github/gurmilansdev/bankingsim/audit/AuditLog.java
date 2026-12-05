package io.github.gurmilansdev.bankingsim.audit;

/**
 * The append-only audit log (ADR-0012). Two ways to write, for two different guarantees.
 */
public interface AuditLog {

    /**
     * Writes the entry <strong>in the caller's transaction</strong>, which must be active: the entry is
     * committed with the action it describes, or rolled back with it. No confirmed action without its
     * trace, no trace of success for an action that was undone. If the entry cannot be written, the
     * action fails: that is intended.
     *
     * <p>Also for negative outcomes that change state (a failed login that raises a counter): they are
     * results, not exceptions, and commit together with their entry.
     *
     * @throws org.springframework.transaction.IllegalTransactionStateException without an active transaction
     */
    void record(AuditEvent event);

    /**
     * Writes the entry in a transaction of its own, for what has no transaction to join: an access
     * refused by the security chain, a read of a resource that is missing or someone else's, a
     * business operation refused and already rolled back.
     *
     * <p>Never call it from inside the transaction that is failing: it would suspend a transaction
     * that holds locks and a connection, and take a second connection from the pool.
     *
     * @throws IllegalStateException if called inside an active transaction
     */
    void recordOnItsOwn(AuditEvent event);
}
