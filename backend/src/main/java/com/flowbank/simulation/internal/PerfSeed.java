package com.flowbank.simulation.internal;

import java.util.UUID;

import com.flowbank.identity.IdentityDirectory;
import com.flowbank.ledger.AccountProduct;
import com.flowbank.ledger.AccountSummary;
import com.flowbank.ledger.Channel;
import com.flowbank.ledger.LedgerAccountsApi;
import com.flowbank.ledger.LedgerPostingApi;
import com.flowbank.ledger.LedgerReconciliationApi;
import com.flowbank.ledger.PostingCommand;
import com.flowbank.platform.web.ApplicationException;
import com.flowbank.platform.web.ErrorCode;
import com.flowbank.shared.Money;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Users and accounts of the load tests (M10), created at startup with the {@code perf} profile only,
 * and only on a database marked as a performance database ({@link PerfDatabaseGuard}): anywhere else
 * the application refuses to start.
 * <ul>
 *   <li>{@code perf-001…perf-NNN@flowbank.test}: one checking account each, with a balance large
 *       enough for the independent transfers;</li>
 *   <li>{@code perf-hot-1…@flowbank.test}: the "hot" accounts of the contention scenario, with a
 *       small balance, so that concurrent transfers run out of money and must be refused.</li>
 * </ul>
 * Deterministic and idempotent like the demo seed: users by email, an account only for a user who
 * has none, the deposit only on an account with no entry yet, through the ordinary posting path. The
 * run ends with a reconciliation, so restarting the perf backend is also how the ledger is
 * reconciled after a scenario.
 */
@Component
@Profile("perf")
class PerfSeed implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PerfSeed.class);

    private final PerfDatabaseGuard guard;

    private final IdentityDirectory identity;

    private final LedgerAccountsApi accounts;

    private final LedgerPostingApi posting;

    private final LedgerReconciliationApi reconciliation;

    private final int users;

    private final long balanceMinor;

    private final int hotUsers;

    private final long hotBalanceMinor;

    // Credentials of synthetic load-test users on a local database: never a real password.
    private final String password;

    PerfSeed(PerfDatabaseGuard guard, IdentityDirectory identity, LedgerAccountsApi accounts, LedgerPostingApi posting,
            LedgerReconciliationApi reconciliation, @Value("${flowbank.perf.users:100}") int users,
            @Value("${flowbank.perf.balance-minor:10000000}") long balanceMinor,
            @Value("${flowbank.perf.hot-users:2}") int hotUsers,
            @Value("${flowbank.perf.hot-balance-minor:10000}") long hotBalanceMinor,
            @Value("${flowbank.perf.password:perf-password-only}") String password) {
        this.guard = guard;
        this.identity = identity;
        this.accounts = accounts;
        this.posting = posting;
        this.reconciliation = reconciliation;
        this.users = users;
        this.balanceMinor = balanceMinor;
        this.hotUsers = hotUsers;
        this.hotBalanceMinor = hotBalanceMinor;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        guard.requirePerfDatabase();

        int funded = 0;
        for (int i = 1; i <= users; i++) {
            funded += fundedAccount("perf-%03d@flowbank.test".formatted(i), "Utente Carico %03d".formatted(i), balanceMinor);
        }
        for (int i = 1; i <= hotUsers; i++) {
            funded += fundedAccount("perf-hot-%d@flowbank.test".formatted(i), "Conto Caldo %d".formatted(i), hotBalanceMinor);
        }

        LedgerReconciliationApi.Report report = reconciliation.reconcile("perf-seed");
        log.info("Perf seed: {} users and {} hot users, {} deposits made now; reconciliation {} on {} accounts, {} mismatches",
                users, hotUsers, funded, report.status(), report.accountsChecked(), report.mismatches().size());
    }

    /** 1 if this run made the deposit, 0 if the account already had entries. */
    private int fundedAccount(String email, String fullName, long cents) {
        UUID user = identity.ensureUser(email, password, fullName);
        AccountSummary account = accounts.ensureCustomerAccount(user, AccountProduct.CHECKING, "Conto corrente", "EUR");
        try {
            posting.post(new PostingCommand.Deposit(account.id(), Money.of(cents, "EUR"), Channel.SIMULATOR, null,
                    "Fondi del test di carico", 0L));
            return 1;
        }
        catch (ApplicationException ex) {
            if (ex.code() == ErrorCode.CONCURRENT_MODIFICATION) {
                return 0;
            }
            throw ex;
        }
    }
}
