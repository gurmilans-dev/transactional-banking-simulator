package io.github.gurmilansdev.bankingsim.platform.metrics;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Runs something when the current transaction commits, and never if it rolls back. A counter of
 * "transfers posted" incremented inside the transaction would count the ones rolled back afterwards,
 * for instance when the idempotency record that follows them fails.
 */
public final class AfterCommit {

    private AfterCommit() {
    }

    /** After the commit of the current transaction; at once if there is none. */
    public static void run(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }
}
