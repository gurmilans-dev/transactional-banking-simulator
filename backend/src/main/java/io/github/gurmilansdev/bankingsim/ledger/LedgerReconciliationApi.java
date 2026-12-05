package io.github.gurmilansdev.bankingsim.ledger;

import java.util.List;
import java.util.UUID;

/**
 * Checks the accounting invariants that only a full read can verify (domain model §7.2): balances
 * equal to their entries (INV-03), sequences and running balances without gaps (INV-05), two
 * coherent entries per transfer (INV-01) and a zero sum per currency (INV-02).
 */
public interface LedgerReconciliationApi {

    /** Runs the four checks on one consistent snapshot and records the run. Never corrects anything. */
    Report reconcile(String triggeredBy);

    enum Status {
        PASSED, FAILED
    }

    record Report(UUID runId, Status status, int accountsChecked, List<Mismatch> mismatches) {
    }

    /** One discrepancy: which check, on what (an account, a transfer or a currency), expected and found. */
    record Mismatch(String check, String subject, String expected, String found) {
    }
}
