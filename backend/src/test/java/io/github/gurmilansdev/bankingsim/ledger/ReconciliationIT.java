package io.github.gurmilansdev.bankingsim.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

import io.github.gurmilansdev.bankingsim.ledger.LedgerReconciliationApi.Mismatch;
import io.github.gurmilansdev.bankingsim.ledger.LedgerReconciliationApi.Report;
import io.github.gurmilansdev.bankingsim.ledger.LedgerReconciliationApi.Status;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The reconciliation (domain model §7.2): silent on a ledger written by the engine, loud otherwise. */
@IntegrationTest
class ReconciliationIT {

    @Autowired
    private LedgerAccountsApi accounts;

    @Autowired
    private LedgerPostingApi posting;

    @Autowired
    private LedgerReconciliationApi reconciliation;

    @Autowired
    private TestDatabase database;

    @Test
    void passesOnALedgerWrittenByTheEngine() {
        LedgerFixtures ledger = new LedgerFixtures(accounts, posting, database);
        AccountSummary alice = ledger.fundedAccount(10_000);
        ledger.transfer(alice, ledger.fundedAccount(0), 2_500);

        Report report = reconciliation.reconcile("ReconciliationIT");

        assertThat(report.status()).isEqualTo(Status.PASSED);
        assertThat(report.accountsChecked()).isGreaterThanOrEqualTo(3);
        assertThat(recordedRuns(report, "PASSED")).isEqualTo(1);
    }

    @Test
    void detectsBalancesChangedBehindTheEngine() throws SQLException {
        LedgerFixtures ledger = new LedgerFixtures(accounts, posting, database);
        AccountSummary alice = ledger.fundedAccount(10_000);
        AccountSummary bob = ledger.fundedAccount(10_000);

        // +x on one account and -x on the other: the total per currency still sums to zero.
        try {
            shiftBalances(alice, bob, 500);

            Report report = reconciliation.reconcile("ReconciliationIT");

            assertThat(report.status()).isEqualTo(Status.FAILED);
            assertThat(report.mismatches()).filteredOn(m -> m.check().equals("BALANCE_EQUALS_ENTRIES"))
                    .extracting(Mismatch::subject)
                    .containsExactlyInAnyOrder(alice.id().toString(), bob.id().toString());
            assertThat(report.mismatches()).filteredOn(m -> m.check().equals("ACCOUNT_MATCHES_LAST_ENTRY"))
                    .hasSize(2);
            assertThat(report.mismatches()).noneMatch(m -> m.check().equals("CURRENCY_SUMS_TO_ZERO"));
            assertThat(recordedRuns(report, "FAILED")).isEqualTo(1);
        }
        finally {
            shiftBalances(alice, bob, -500);
        }
        assertThat(reconciliation.reconcile("ReconciliationIT").status()).isEqualTo(Status.PASSED);
    }

    /** As the owner, outside the engine: what only a defect, or a manual intervention, could do. */
    private void shiftBalances(AccountSummary up, AccountSummary down, long cents) throws SQLException {
        try (Connection owner = database.connectAsOwner();
                PreparedStatement update = owner.prepareStatement(
                        "UPDATE ledger.account SET balance_minor = balance_minor + ? WHERE id = ?")) {
            owner.setAutoCommit(false);
            update.setLong(1, cents);
            update.setObject(2, up.id());
            update.executeUpdate();
            update.setLong(1, -cents);
            update.setObject(2, down.id());
            update.executeUpdate();
            owner.commit();
        }
    }

    private long recordedRuns(Report report, String status) {
        return new LedgerFixtures(accounts, posting, database).count(
                "SELECT count(*) FROM ledger.reconciliation_run WHERE id = ? AND status = ? AND finished_at IS NOT NULL",
                report.runId(), status);
    }
}
