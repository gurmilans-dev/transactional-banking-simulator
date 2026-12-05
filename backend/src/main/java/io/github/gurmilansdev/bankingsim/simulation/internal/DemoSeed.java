package io.github.gurmilansdev.bankingsim.simulation.internal;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.identity.IdentityDirectory;
import io.github.gurmilansdev.bankingsim.ledger.AccountProduct;
import io.github.gurmilansdev.bankingsim.ledger.AccountSummary;
import io.github.gurmilansdev.bankingsim.ledger.Channel;
import io.github.gurmilansdev.bankingsim.ledger.LedgerAccountsApi;
import io.github.gurmilansdev.bankingsim.ledger.LedgerPostingApi;
import io.github.gurmilansdev.bankingsim.ledger.LedgerReconciliationApi;
import io.github.gurmilansdev.bankingsim.ledger.PostingCommand;
import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import io.github.gurmilansdev.bankingsim.shared.Money;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Minimal demo data (FR-SI-01, implementation plan M4), created at startup with the {@code demo}
 * profile only. There is no global lock: every step is idempotent by a natural key and protected by
 * the locks of the ordinary operations (RC-26):
 * <ul>
 *   <li>counterparties by system code, users by email (both unique in the database);</li>
 *   <li>an account only for a user who has none;</li>
 *   <li>the initial deposit with the precondition "the account has no entry yet", checked under the
 *       account lock: a second run, or a concurrent one, cannot deposit twice;</li>
 *   <li>the sample history only in the run whose initial deposit succeeded.</li>
 * </ul>
 * A third user, Giulia, gets months of generated history for the analytics (FR-SI-02): through the
 * same posting path, deterministic, on her own account only ({@link HistoryGenerator}).
 *
 * The run ends with a reconciliation, whose result goes to the log.
 */
@Component
@Profile("demo")
class DemoSeed implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoSeed.class);

    private final IdentityDirectory identity;

    private final LedgerAccountsApi accounts;

    private final LedgerPostingApi posting;

    private final LedgerReconciliationApi reconciliation;

    private final HistoryGenerator history;

    private final long historySeed;

    private final int historyMonths;

    /** Published in the README: whoever reaches the server can sign in with it. */
    static final String PUBLIC_DEMO_PASSWORD = "demo-password-only";

    // Demo credentials of a simulated bank, overridable: never a real password.
    private final String demoPassword;

    DemoSeed(IdentityDirectory identity, LedgerAccountsApi accounts, LedgerPostingApi posting,
            LedgerReconciliationApi reconciliation, HistoryGenerator history,
            @Value("${bankingsim.demo.password:" + PUBLIC_DEMO_PASSWORD + "}") String demoPassword,
            @Value("${bankingsim.demo.history.seed:20261119}") long historySeed,
            @Value("${bankingsim.demo.history.months:6}") int historyMonths,
            @Value("${server.address:}") String serverAddress) {
        requireLoopbackForThePublicPassword(serverAddress, demoPassword);
        this.identity = identity;
        this.accounts = accounts;
        this.posting = posting;
        this.reconciliation = reconciliation;
        this.history = history;
        this.historySeed = historySeed;
        this.historyMonths = historyMonths;
        this.demoPassword = demoPassword;
    }

    /**
     * The demo users with the published password exist only on a server bound to this machine. Bound
     * to another address (or to every address, with no {@code server.address}), the application does
     * not start, unless the password was replaced ({@code BANKINGSIM_DEMO_PASSWORD}). The check runs when
     * the bean is created: before the server starts listening, and before any user exists.
     */
    static void requireLoopbackForThePublicPassword(String serverAddress, String demoPassword) {
        if (!PUBLIC_DEMO_PASSWORD.equals(demoPassword) || isLoopback(serverAddress)) {
            return;
        }
        throw new IllegalStateException("The demo profile with the published password must listen on a loopback "
                + "address, not on '" + serverAddress + "': set BANKINGSIM_SERVER_ADDRESS=127.0.0.1, or replace the "
                + "password with BANKINGSIM_DEMO_PASSWORD");
    }

    private static boolean isLoopback(String address) {
        if (address.isBlank()) {
            return false;
        }
        try {
            return InetAddress.getByName(address).isLoopbackAddress();
        } catch (UnknownHostException ex) {
            return false;
        }
    }

    @Override
    public void run(ApplicationArguments args) {
        AccountSummary supermarket = counterparty("CP:supermarket", "Supermercato Centrale");
        AccountSummary landlord = counterparty("CP:landlord", "Immobiliare Aurora");

        AccountSummary alice = checkingAccount("alice@bankingsim.demo", "Alice Rossi");
        AccountSummary bob = checkingAccount("bob@bankingsim.demo", "Bob Bianchi");

        // Both initial deposits first: a transfer to Bob would otherwise give his account an entry,
        // and his own initial deposit would be skipped by its precondition.
        boolean aliceIsNew = initialDeposit(alice, 250_000, "Stipendio di ottobre");
        initialDeposit(bob, 80_000, "Deposito iniziale");
        if (aliceIsNew) {
            transfer(alice, supermarket, 4_520, "Spesa settimanale", "GROCERIES");
            transfer(alice, landlord, 65_000, "Affitto di novembre", "HOUSING");
            transfer(alice, bob, 3_000, "Cena di sabato", "DINING");
        }

        // Months of history for the analytics, on an account nobody else uses.
        AccountSummary giulia = checkingAccount("giulia@bankingsim.demo", "Giulia Verdi");
        int generated = history.generate(giulia, historySeed, historyMonths);
        log.info("Demo history: {} movements generated for giulia@bankingsim.demo (seed {}, {} months)", generated,
                historySeed, historyMonths);

        LedgerReconciliationApi.Report report = reconciliation.reconcile("demo-seed");
        log.info("Demo seed done: users alice@bankingsim.demo and bob@bankingsim.demo; reconciliation {} on {} accounts",
                report.status(), report.accountsChecked());
        log.info("Demo account numbers: Alice {}, Bob {}, supermarket {}, landlord {}", alice.accountNumber(),
                bob.accountNumber(), supermarket.accountNumber(), landlord.accountNumber());
    }

    // Find-or-create under the ledger's advisory locks: two seeds at once cannot open two of anything.
    private AccountSummary counterparty(String code, String name) {
        return accounts.ensureSystemAccount(code, name, "EUR", true);
    }

    private AccountSummary checkingAccount(String email, String fullName) {
        UUID user = identity.ensureUser(email, demoPassword, fullName);
        return accounts.ensureCustomerAccount(user, AccountProduct.CHECKING, "Conto corrente", "EUR");
    }

    /** True only if this run made the deposit; false if the account already had entries. */
    private boolean initialDeposit(AccountSummary account, long cents, String description) {
        try {
            posting.post(new PostingCommand.Deposit(account.id(), Money.of(cents, "EUR"), Channel.SIMULATOR, null,
                    description, 0L));
            return true;
        }
        catch (ApplicationException ex) {
            if (ex.code() == ErrorCode.CONCURRENT_MODIFICATION) {
                return false;
            }
            throw ex;
        }
    }

    private void transfer(AccountSummary from, AccountSummary to, long cents, String description, String category) {
        posting.post(new PostingCommand.CustomerTransfer(from.ownerUserId(), from.id(), to.accountNumber(),
                Money.of(cents, "EUR"), description, category, Channel.SIMULATOR));
    }
}
