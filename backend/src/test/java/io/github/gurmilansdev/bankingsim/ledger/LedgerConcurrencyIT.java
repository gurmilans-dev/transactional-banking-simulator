package io.github.gurmilansdev.bankingsim.ledger;

import static io.github.gurmilansdev.bankingsim.ledger.LedgerPostingIT.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import io.github.gurmilansdev.bankingsim.ledger.persistence.SqlStates;
import io.github.gurmilansdev.bankingsim.ledger.persistence.TransactionLimits;
import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.LockHolder;
import io.github.gurmilansdev.bankingsim.support.PgActivity;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Concurrency on the accounts (domain model §8, §9), with forced interleavings (ADR-0013): the test
 * holds the lock of an account row, waits until the postings under test are really queued behind it
 * in {@code pg_stat_activity}, then releases it. The dangerous order happens on every run. Each test
 * ends with a reconciliation, which must pass.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class LedgerConcurrencyIT {

    @Autowired
    private LedgerAccountsApi accounts;

    @Autowired
    private LedgerPostingApi posting;

    @Autowired
    private LedgerReconciliationApi reconciliation;

    @Autowired
    private TestDatabase database;

    @Autowired
    private TransactionLimits limits;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private LedgerFixtures ledger;

    private PgActivity activity;

    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        ledger = new LedgerFixtures(accounts, posting, database);
        activity = new PgActivity(database);
        executor = Executors.newVirtualThreadPerTaskExecutor();
    }

    @AfterEach
    void theLedgerStillReconciles() {
        executor.close();
        assertThat(reconciliation.reconcile("LedgerConcurrencyIT").mismatches()).isEmpty();
    }

    @Test
    void twoPaymentsQueuedOnTheSameAccountCannotBothSpendTheBalance() throws Exception {
        // RC-01, and RC-03: the second payment must see the balance left by the first, not the one it
        // could have read before waiting. A stale read would let both succeed (a lost update).
        AccountSummary alice = ledger.fundedAccount(10_000);
        AccountSummary bob = ledger.fundedAccount(0);
        AccountSummary carol = ledger.fundedAccount(0);

        List<Future<PostedTransfer>> payments = new ArrayList<>();
        try (LockHolder holder = lockAccount(alice)) {
            payments.add(executor.submit(() -> ledger.transfer(alice, bob, 7_000)));
            payments.add(executor.submit(() -> ledger.transfer(alice, carol, 7_000)));
            activity.awaitApplicationSessionsWaiting(2);
            assertThat(payments).noneMatch(Future::isDone);
        }

        Outcomes outcomes = Outcomes.of(payments);
        assertThat(outcomes.succeeded()).isEqualTo(1);
        assertThat(outcomes.rejectedWith()).containsExactly(ErrorCode.INSUFFICIENT_FUNDS);
        assertThat(ledger.balance(alice)).isEqualTo(3_000);
        assertThat(ledger.balance(bob) + ledger.balance(carol)).isEqualTo(7_000);
    }

    @Test
    void manyParallelPaymentsSpendExactlyTheBalance() throws Exception {
        // RC-01 again, as a burst of simultaneous starts: an extra check, not the proof (ADR-0013).
        AccountSummary alice = ledger.fundedAccount(10_000);
        AccountSummary bob = ledger.fundedAccount(0);
        CountDownLatch start = new CountDownLatch(1);

        List<Future<PostedTransfer>> payments = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            payments.add(executor.submit(() -> {
                start.await();
                return ledger.transfer(alice, bob, 2_000);
            }));
        }
        start.countDown();

        Outcomes outcomes = Outcomes.of(payments);
        assertThat(outcomes.succeeded()).isEqualTo(5);
        assertThat(outcomes.rejectedWith()).hasSize(3).containsOnly(ErrorCode.INSUFFICIENT_FUNDS);
        assertThat(ledger.balance(alice)).isZero();
        assertThat(ledger.balance(bob)).isEqualTo(10_000);
    }

    @Test
    void crossedTransfersQueueUpInsteadOfDeadlocking(CapturedOutput output) throws Exception {
        // RC-02: A→B and B→A both lock the same account first, so neither can hold what the other needs.
        AccountSummary a = ledger.fundedAccount(10_000);
        AccountSummary b = ledger.fundedAccount(10_000);
        AccountSummary lockedFirst = a.id().compareTo(b.id()) < 0 ? a : b;

        List<Future<PostedTransfer>> transfers = new ArrayList<>();
        try (LockHolder holder = lockAccount(lockedFirst)) {
            transfers.add(executor.submit(() -> ledger.transfer(a, b, 1_000)));
            transfers.add(executor.submit(() -> ledger.transfer(b, a, 1_000)));
            activity.awaitApplicationSessionsWaiting(2);
        }
        assertThat(Outcomes.of(transfers).succeeded()).isEqualTo(2);

        // And repeatedly, in parallel.
        for (int round = 0; round < 25; round++) {
            List<Future<PostedTransfer>> pair = List.of(
                    executor.submit(() -> ledger.transfer(a, b, 100)),
                    executor.submit(() -> ledger.transfer(b, a, 100)));
            assertThat(Outcomes.of(pair).succeeded()).isEqualTo(2);
        }

        assertThat(ledger.balance(a)).isEqualTo(10_000);
        assertThat(ledger.balance(b)).isEqualTo(10_000);
        assertThat(output.getOut()).doesNotContain("Deadlock while posting");
    }

    @Test
    void anAccountLockedTooLongMakesThePostingFailAsBusyWithoutChanges() throws Exception {
        // Architecture §10.3: at most 3 s waiting for a lock, then ACCOUNT_BUSY (retryable).
        AccountSummary alice = ledger.fundedAccount(10_000);
        AccountSummary bob = ledger.fundedAccount(0);

        try (LockHolder holder = lockAccount(alice)) {
            long start = System.nanoTime();
            assertRejected(() -> ledger.transfer(alice, bob, 1_000), ErrorCode.ACCOUNT_BUSY);
            Duration waited = Duration.ofNanos(System.nanoTime() - start);

            assertThat(waited).isBetween(Duration.ofMillis(2_900), Duration.ofSeconds(5));
        }
        assertThat(ledger.balance(alice)).isEqualTo(10_000);
        assertThat(ledger.balance(bob)).isZero();
    }

    @Test
    void aStatementLongerThanTheLimitAbortsTheWholeTransaction() {
        // The mechanism of the limits: statement_timeout cancels the statement and aborts the transaction.
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        long start = System.nanoTime();

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            limits.apply(Duration.ofSeconds(1), Duration.ofMillis(500));
            jdbc.sql("SELECT pg_sleep(3)").query().singleValue();
        })).satisfies(ex -> assertThat(SqlStates.of(ex)).isEqualTo(SqlStates.QUERY_CANCELED));

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    }

    private LockHolder lockAccount(AccountSummary account) throws java.sql.SQLException {
        return LockHolder.rowLocks(database, "SELECT id FROM ledger.account WHERE id = '" + account.id() + "' FOR UPDATE");
    }

    /** How a set of concurrent postings ended: how many succeeded, and the codes of the others. */
    private record Outcomes(int succeeded, List<ErrorCode> rejectedWith) {

        static Outcomes of(List<? extends Future<?>> futures) throws InterruptedException {
            int succeeded = 0;
            List<ErrorCode> rejected = new ArrayList<>();
            for (Future<?> future : futures) {
                try {
                    future.get(20, TimeUnit.SECONDS);
                    succeeded++;
                }
                catch (ExecutionException ex) {
                    if (ex.getCause() instanceof ApplicationException rejection) {
                        rejected.add(rejection.code());
                    }
                    else {
                        throw new AssertionError("unexpected failure", ex.getCause());
                    }
                }
                catch (java.util.concurrent.TimeoutException ex) {
                    throw new AssertionError("posting did not finish", ex);
                }
            }
            return new Outcomes(succeeded, rejected);
        }
    }
}
