package io.github.gurmilansdev.bankingsim.simulation.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import io.github.gurmilansdev.bankingsim.identity.IdentityDirectory;
import io.github.gurmilansdev.bankingsim.ledger.AccountSummary;
import io.github.gurmilansdev.bankingsim.ledger.LedgerAccountsApi;
import io.github.gurmilansdev.bankingsim.ledger.LedgerPostingApi;
import io.github.gurmilansdev.bankingsim.ledger.LedgerReconciliationApi;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * RC-26: the demo seed has no global lock, yet two seeds at once, and a third one later, leave
 * exactly the data of one seed: every step is idempotent by natural key under the ledger's locks.
 * The reconciliation alone would not notice a double seed: WORLD would be debited twice as well.
 */
@IntegrationTest
class DemoSeedConcurrencyIT {

    private static final long SEED = 20261119;

    private static final int MONTHS = 6;

    /** Zero while the account does not exist yet: the seed opens it. */
    private static final String SUPERMARKET_BALANCE =
            "SELECT coalesce(sum(balance_minor), 0) FROM ledger.account WHERE system_code = 'CP:supermarket'";

    private static final String SUPERMARKET_ENTRIES = """
            SELECT count(*) FROM ledger.ledger_entry e JOIN ledger.account a ON a.id = e.account_id
            WHERE a.system_code = 'CP:supermarket'""";

    @Autowired
    private IdentityDirectory identity;

    @Autowired
    private LedgerAccountsApi accounts;

    @Autowired
    private LedgerPostingApi posting;

    @Autowired
    private LedgerReconciliationApi reconciliation;

    @Autowired
    private HistoryGenerator history;

    @Autowired
    private TestDatabase database;

    @Test
    void twoSeedsAtOnceAndOneMoreLaterSeedOnce() throws Exception {
        // CP:supermarket is shared: HistoryGeneratorIT posts groceries to it as well, in the same database and
        // in an order that depends on the platform. The seeds own what they add to it, read against this.
        long supermarketBalanceBefore = number(SUPERMARKET_BALANCE);
        long supermarketEntriesBefore = number(SUPERMARKET_ENTRIES);

        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> seeds = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 2; i++) {
                seeds.add(executor.submit(() -> {
                    start.await();
                    seed().run(null);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> seed : seeds) {
                seed.get();
            }
        }
        seed().run(null);

        assertThat(number("SELECT count(*) FROM identity.app_user WHERE email IN ('alice@bankingsim.demo', 'bob@bankingsim.demo')"))
                .isEqualTo(2);
        assertThat(number(customerAccounts("alice@bankingsim.demo", "count(*)"))).isEqualTo(1);
        assertThat(number(customerAccounts("bob@bankingsim.demo", "count(*)"))).isEqualTo(1);
        // 2,500.00 salary - 45.20 groceries - 650.00 rent - 30.00 dinner; Bob 800.00 + 30.00.
        assertThat(number(customerAccounts("alice@bankingsim.demo", "sum(a.balance_minor)"))).isEqualTo(177_480);
        assertThat(number(customerAccounts("bob@bankingsim.demo", "sum(a.balance_minor)"))).isEqualTo(83_000);
        // One account per counterparty code of the seed, although three seeds ran (other tests add CP: codes of their own).
        String codes = HistoryGenerator.COUNTERPARTIES.keySet().stream().map(code -> "'" + code + "'")
                .collect(java.util.stream.Collectors.joining(", "));
        assertThat(number("SELECT count(*) FROM ledger.account WHERE system_code IN (" + codes + ")"))
                .isEqualTo(HistoryGenerator.COUNTERPARTIES.size());

        // Giulia's history: the plan of her account, posted once although three seeds ran.
        assertThat(number(customerAccounts("giulia@bankingsim.demo", "count(*)"))).isEqualTo(1);
        AccountSummary giulia = accounts.account(java.util.UUID.fromString(
                text(customerAccounts("giulia@bankingsim.demo", "a.id::text")))).orElseThrow();
        List<HistoryGenerator.Step> plan = HistoryGenerator.plan(SEED, giulia.openedAt(), MONTHS);
        assertThat(plan).hasSizeGreaterThan(60);
        assertThat(giulia.entrySeq()).isEqualTo(plan.size());
        long income = plan.stream().filter(step -> step.counterparty() == null).mapToLong(HistoryGenerator.Step::amountMinor).sum();
        long spent = plan.stream().filter(step -> step.counterparty() != null).mapToLong(HistoryGenerator.Step::amountMinor).sum();
        assertThat(giulia.balance().amountMinor()).isEqualTo(income - spent);
        List<HistoryGenerator.Step> groceries = plan.stream()
                .filter(step -> "CP:supermarket".equals(step.counterparty())).toList();
        assertThat(groceries).isNotEmpty();
        long groceriesMinor = groceries.stream().mapToLong(HistoryGenerator.Step::amountMinor).sum();
        assertThat(number(SUPERMARKET_BALANCE) - supermarketBalanceBefore)
                .as("Alice's 45.20 plus Giulia's groceries").isEqualTo(4_520 + groceriesMinor);
        assertThat(number(SUPERMARKET_ENTRIES) - supermarketEntriesBefore)
                .as("one entry for Alice's groceries and one per grocery of Giulia's plan").isEqualTo(1 + groceries.size());
        assertThat(reconciliation.reconcile("DemoSeedConcurrencyIT").status()).isEqualTo(LedgerReconciliationApi.Status.PASSED);
    }

    private DemoSeed seed() {
        return new DemoSeed(identity, accounts, posting, reconciliation, history, "demo-password-only", SEED, MONTHS,
                "127.0.0.1");
    }

    private static String customerAccounts(String email, String aggregate) {
        return """
                SELECT %s FROM ledger.account a JOIN identity.app_user u ON u.id = a.owner_user_id
                WHERE u.email = '%s' AND a.type = 'CUSTOMER'""".formatted(aggregate, email);
    }

    private String text(String sql) throws SQLException {
        try (Connection app = database.connectAsApp(); PreparedStatement statement = app.prepareStatement(sql);
                ResultSet result = statement.executeQuery()) {
            result.next();
            return result.getString(1);
        }
    }

    private long number(String sql) throws SQLException {
        try (Connection app = database.connectAsApp(); PreparedStatement statement = app.prepareStatement(sql);
                ResultSet result = statement.executeQuery()) {
            result.next();
            return result.getLong(1);
        }
    }
}
