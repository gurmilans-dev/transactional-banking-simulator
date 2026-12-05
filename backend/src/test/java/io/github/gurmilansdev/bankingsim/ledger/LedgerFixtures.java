package io.github.gurmilansdev.bankingsim.ledger;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.shared.Money;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;

/**
 * Accounts and transfers for the ledger tests, made only through the public API of the module, so
 * the ledger stays consistent and the reconciliation keeps passing. Each test gets its own accounts.
 */
final class LedgerFixtures {

    private final LedgerAccountsApi accounts;

    private final LedgerPostingApi posting;

    private final TestDatabase database;

    LedgerFixtures(LedgerAccountsApi accounts, LedgerPostingApi posting, TestDatabase database) {
        this.accounts = accounts;
        this.posting = posting;
        this.database = database;
    }

    static Money euros(long cents) {
        return Money.of(cents, "EUR");
    }

    /** A new customer account of a new user, with this balance deposited from WORLD. */
    AccountSummary fundedAccount(long cents) {
        return fundedAccount(UUID.randomUUID(), cents);
    }

    AccountSummary fundedAccount(UUID owner, long cents) {
        AccountSummary account = accounts.openCustomerAccount(owner, AccountProduct.CHECKING, "Test account", "EUR");
        if (cents > 0) {
            posting.post(new PostingCommand.Deposit(account.id(), euros(cents), Channel.OPERATOR, null, "funding", null));
        }
        return accounts.account(account.id()).orElseThrow();
    }

    PostedTransfer transfer(AccountSummary from, AccountSummary to, long cents) {
        return posting.post(new PostingCommand.CustomerTransfer(from.ownerUserId(), from.id(), to.accountNumber(),
                euros(cents), "test transfer", null, Channel.WEB));
    }

    long balance(AccountSummary account) {
        return accounts.account(account.id()).orElseThrow().balance().amountMinor();
    }

    long entrySeq(AccountSummary account) {
        return accounts.account(account.id()).orElseThrow().entrySeq();
    }

    /** Rows of a query with one integer result, read on a dedicated connection of the application. */
    long count(String sql, Object... parameters) {
        try (Connection connection = database.connectAsApp();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setObject(i + 1, parameters[i]);
            }
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getLong(1);
            }
        }
        catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Changes the status of an account as the owner: there is no operations API yet (M5). */
    void setStatus(AccountSummary account, AccountStatus status) {
        try (Connection owner = database.connectAsOwner();
                PreparedStatement statement = owner.prepareStatement(
                        "UPDATE ledger.account SET status = ?, closed_at = CASE WHEN ? = 'CLOSED' THEN now() END WHERE id = ?")) {
            statement.setString(1, status.name());
            statement.setString(2, status.name());
            statement.setObject(3, account.id());
            statement.executeUpdate();
        }
        catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
