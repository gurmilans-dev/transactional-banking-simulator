package io.github.gurmilansdev.bankingsim.support.modularity.audit;

import io.github.gurmilansdev.bankingsim.support.modularity.ledger.Transfer;

/**
 * Fixture, FORBIDDEN: {@code audit} does not declare {@code ledger} among its allowed
 * dependencies, and since {@code ledger} depends on {@code audit} this also closes a cycle.
 */
public class TransferAuditor {

    public String describe(Transfer transfer) {
        return "transfer " + transfer.requestId().value();
    }
}
