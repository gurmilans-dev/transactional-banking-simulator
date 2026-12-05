package io.github.gurmilansdev.bankingsim.simulation.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import io.github.gurmilansdev.bankingsim.ledger.AccountProduct;
import io.github.gurmilansdev.bankingsim.ledger.AccountSummary;
import io.github.gurmilansdev.bankingsim.ledger.Channel;
import io.github.gurmilansdev.bankingsim.ledger.LedgerAccountsApi;
import io.github.gurmilansdev.bankingsim.ledger.LedgerPostingApi;
import io.github.gurmilansdev.bankingsim.ledger.LedgerReconciliationApi;
import io.github.gurmilansdev.bankingsim.ledger.PostingCommand;
import io.github.gurmilansdev.bankingsim.platform.time.BusinessCalendar;
import io.github.gurmilansdev.bankingsim.shared.Money;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The history generator (FR-SI-02, DI-29): reproducible, through the ledger's posting path, safe to
 * run again or twice at once, and never on an account someone has used.
 */
@IntegrationTest
class HistoryGeneratorIT {

    private static final long SEED = 42;

    private static final int MONTHS = 3;

    @Autowired
    private HistoryGenerator generator;

    @Autowired
    private LedgerAccountsApi accounts;

    @Autowired
    private LedgerPostingApi posting;

    @Autowired
    private LedgerReconciliationApi reconciliation;

    @Autowired
    private TestDatabase database;

    @Test
    void thePlanIsAFunctionOfTheSeedAndOfTheOpeningDate() {
        Instant until = Instant.parse("2026-11-17T10:00:00Z");

        List<HistoryGenerator.Step> plan = HistoryGenerator.plan(SEED, until, MONTHS);

        assertThat(HistoryGenerator.plan(SEED, until, MONTHS)).isEqualTo(plan);
        assertThat(HistoryGenerator.plan(SEED + 1, until, MONTHS)).isNotEqualTo(plan);
        assertThat(plan).isSortedAccordingTo((a, b) -> a.at().compareTo(b.at()));
        assertThat(plan).allSatisfy(step -> assertThat(step.at()).isBefore(until));
        Set<YearMonth> months = new HashSet<>();
        plan.forEach(step -> months.add(BusinessCalendar.monthOf(step.at())));
        assertThat(months).hasSize(MONTHS + 1);
        // Never overdrawn: the running balance of the plan stays at zero or above.
        long balance = 0;
        for (HistoryGenerator.Step step : plan) {
            balance += step.counterparty() == null ? step.amountMinor() : -step.amountMinor();
            assertThat(balance).isNotNegative();
        }
    }

    @Test
    void theHistoryIsPostedInOrderAndASecondRunAddsNothing() throws SQLException {
        AccountSummary account = newAccount();
        List<HistoryGenerator.Step> plan = HistoryGenerator.plan(SEED, account.openedAt(), MONTHS);

        int posted = generator.generate(account, SEED, MONTHS);
        int again = generator.generate(account, SEED, MONTHS);

        assertThat(posted).isEqualTo(plan.size());
        assertThat(again).isZero();
        AccountSummary after = accounts.account(account.id()).orElseThrow();
        assertThat(after.entrySeq()).isEqualTo(plan.size());
        long expected = plan.stream().mapToLong(step -> step.counterparty() == null ? step.amountMinor() : -step.amountMinor()).sum();
        assertThat(after.balance()).isEqualTo(Money.of(expected, "EUR"));
        // Entry number and date aligned on the account: the statement reads as a real one.
        assertThat(dates(account)).isSortedAccordingTo(Instant::compareTo).first().isEqualTo(plan.getFirst().at());
        assertThat(reconciliation.reconcile("HistoryGeneratorIT").status()).isEqualTo(LedgerReconciliationApi.Status.PASSED);
    }

    @Test
    void twoRunsAtOnceLeaveTheStateOfOne() throws Exception {
        AccountSummary account = newAccount();
        int planned = HistoryGenerator.plan(SEED, account.openedAt(), MONTHS).size();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> runs = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 2; i++) {
                runs.add(executor.submit(() -> {
                    start.await();
                    return generator.generate(account, SEED, MONTHS);
                }));
            }
            start.countDown();
            int total = 0;
            for (Future<Integer> run : runs) {
                total += run.get();
            }
            assertThat(total).as("every step posted once, by one of the two runs").isEqualTo(planned);
        }
        assertThat(accounts.account(account.id()).orElseThrow().entrySeq()).isEqualTo(planned);
    }

    @Test
    void anAccountSomeoneHasUsedIsNeverTouched() {
        AccountSummary account = newAccount();
        posting.post(new PostingCommand.Deposit(account.id(), Money.of(10_000, "EUR"), Channel.OPERATOR, null, "real", null));

        assertThat(generator.generate(account, SEED, MONTHS)).isZero();

        AccountSummary after = accounts.account(account.id()).orElseThrow();
        assertThat(after.entrySeq()).isEqualTo(1);
        assertThat(after.balance()).isEqualTo(Money.of(10_000, "EUR"));
    }

    private AccountSummary newAccount() {
        return accounts.openCustomerAccount(UUID.randomUUID(), AccountProduct.CHECKING, "Storico", "EUR");
    }

    private List<Instant> dates(AccountSummary account) throws SQLException {
        try (Connection app = database.connectAsApp();
                PreparedStatement query = app.prepareStatement(
                        "SELECT posted_at FROM ledger.ledger_entry WHERE account_id = ? ORDER BY account_seq")) {
            query.setObject(1, account.id());
            List<Instant> dates = new ArrayList<>();
            try (ResultSet row = query.executeQuery()) {
                while (row.next()) {
                    dates.add(row.getTimestamp(1).toInstant());
                }
            }
            return dates;
        }
    }
}
