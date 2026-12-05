package io.github.gurmilansdev.bankingsim.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The database as the last line of defence (domain model §4.5, §7.1): deliberately wrong writes,
 * made with plain SQL as the application user, bypassing the posting engine, up to a real commit.
 * Nothing wrong is ever committed, so the ledger stays consistent for the other tests.
 */
@IntegrationTest
class LedgerConstraintsIT {

    private static final String CHECK_VIOLATION = "23514";

    private static final String FOREIGN_KEY_VIOLATION = "23503";

    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    @Autowired
    private LedgerAccountsApi accounts;

    @Autowired
    private LedgerPostingApi posting;

    @Autowired
    private TestDatabase database;

    private AccountSummary alice;

    private AccountSummary bob;

    private AccountSummary carol;

    @BeforeEach
    void accounts() {
        LedgerFixtures ledger = new LedgerFixtures(accounts, posting, database);
        alice = ledger.fundedAccount(10_000);
        bob = ledger.fundedAccount(0);
        carol = ledger.fundedAccount(0);
    }

    @Test
    void aTransferWithoutItsCreditIsInsertedButCannotBeCommitted() throws SQLException {
        // INV-01, deferred: every INSERT succeeds, the COMMIT fails.
        try (Connection app = database.connectAsApp()) {
            app.setAutoCommit(false);
            UUID transfer = insertTransfer(app, alice, bob, 1_000, "EUR");
            insertEntry(app, transfer, alice, "DEBIT", 1_000);

            assertCommitRejectedByTransferBalanced(app);
        }
    }

    @Test
    void aCreditOfAnotherAmountCannotBeCommitted() throws SQLException {
        try (Connection app = database.connectAsApp()) {
            app.setAutoCommit(false);
            UUID transfer = insertTransfer(app, alice, bob, 1_000, "EUR");
            insertEntry(app, transfer, alice, "DEBIT", 1_000);
            insertEntry(app, transfer, bob, "CREDIT", 999);

            assertCommitRejectedByTransferBalanced(app);
        }
    }

    @Test
    void aDebitOnAnAccountOtherThanTheSourceCannotBeCommitted() throws SQLException {
        try (Connection app = database.connectAsApp()) {
            app.setAutoCommit(false);
            UUID transfer = insertTransfer(app, alice, bob, 1_000, "EUR");
            insertEntry(app, transfer, carol, "DEBIT", 1_000);
            insertEntry(app, transfer, bob, "CREDIT", 1_000);

            assertCommitRejectedByTransferBalanced(app);
        }
    }

    @Test
    void aTransferInAnotherCurrencyIsRejectedByTheCompositeForeignKey() throws SQLException {
        // INV-07: the accounts are in EUR, (id, currency) = (alice, USD) does not exist.
        try (Connection app = database.connectAsApp()) {
            app.setAutoCommit(false);
            assertThatThrownBy(() -> insertTransfer(app, alice, bob, 1_000, "USD"))
                    .isInstanceOfSatisfying(SQLException.class,
                            ex -> assertThat(ex.getSQLState()).as(ex.getMessage()).isEqualTo(FOREIGN_KEY_VIOLATION));
            app.rollback();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE ledger.transfer SET description = 'changed'",
            "DELETE FROM ledger.transfer",
            "UPDATE ledger.ledger_entry SET amount_minor = 1",
            "DELETE FROM ledger.ledger_entry" })
    void transfersAndEntriesCanNeverBeChangedNorDeleted(String sql) {
        // INV-06: append-only, by privileges.
        assertRefused(sql + " WHERE false");
    }

    @ParameterizedTest
    @ValueSource(strings = { "currency = 'USD'", "owner_user_id = gen_random_uuid()",
            "account_number = 'FB00000000000000'", "type = 'SYSTEM'", "accepts_customer_transfers = false",
            "min_balance_minor = -100" })
    void theIdentityOfAnAccountCanNeverChange(String assignment) {
        // INV-19: column privileges allow only balance, sequence, status and closing time.
        assertRefused("UPDATE ledger.account SET " + assignment + " WHERE false");
    }

    @Test
    void twoAccountsCanNeverShareANumber() throws SQLException {
        // RC-10, last defence: even if the service drew a number already in use, the insert fails.
        try (Connection app = database.connectAsApp();
                PreparedStatement insert = app.prepareStatement("""
                        INSERT INTO ledger.account (id, account_number, type, owner_user_id, product, display_name,
                                                    currency, accepts_customer_transfers, min_balance_minor, status,
                                                    opened_at)
                        VALUES (gen_random_uuid(), ?, 'CUSTOMER', gen_random_uuid(), 'CHECKING', 'Copy', 'EUR', true, 0,
                                'ACTIVE', now())""")) {
            insert.setString(1, alice.accountNumber());
            assertThatThrownBy(insert::executeUpdate).isInstanceOfSatisfying(SQLException.class,
                    ex -> assertThat(ex.getSQLState()).as(ex.getMessage()).isEqualTo("23505"));
        }
    }

    @Test
    void theBalanceOfACustomerAccountCannotGoBelowItsMinimum() throws SQLException {
        // INV-04: the CHECK is the last defence behind the check under lock.
        try (Connection app = database.connectAsApp();
                PreparedStatement update = app.prepareStatement(
                        "UPDATE ledger.account SET balance_minor = -1 WHERE id = ?")) {
            app.setAutoCommit(false);
            update.setObject(1, alice.id());
            assertThatThrownBy(update::executeUpdate).isInstanceOfSatisfying(SQLException.class,
                    ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
            app.rollback();
        }
    }

    private void assertCommitRejectedByTransferBalanced(Connection app) {
        assertThatThrownBy(app::commit).isInstanceOfSatisfying(SQLException.class, ex -> {
            assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION);
            assertThat(ex.getMessage()).contains("not balanced");
        });
    }

    private void assertRefused(String sql) {
        try (Connection app = database.connectAsApp()) {
            assertThatThrownBy(() -> app.createStatement().execute(sql)).isInstanceOfSatisfying(SQLException.class,
                    ex -> assertThat(ex.getSQLState()).as(ex.getMessage()).isEqualTo(INSUFFICIENT_PRIVILEGE));
        }
        catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static UUID insertTransfer(Connection app, AccountSummary source, AccountSummary destination,
            long amountMinor, String currency) throws SQLException {
        UUID id = UUID.randomUUID();
        try (PreparedStatement insert = app.prepareStatement("""
                INSERT INTO ledger.transfer (id, type, source_account_id, destination_account_id, amount_minor,
                                             currency, channel, posted_at)
                VALUES (?, 'TRANSFER', ?, ?, ?, ?, 'WEB', now())""")) {
            insert.setObject(1, id);
            insert.setObject(2, source.id());
            insert.setObject(3, destination.id());
            insert.setLong(4, amountMinor);
            insert.setString(5, currency);
            insert.executeUpdate();
        }
        return id;
    }

    private static void insertEntry(Connection app, UUID transfer, AccountSummary account, String direction,
            long amountMinor) throws SQLException {
        try (PreparedStatement insert = app.prepareStatement("""
                INSERT INTO ledger.ledger_entry (id, transfer_id, account_id, account_seq, direction, amount_minor,
                                                 currency, balance_after_minor, posted_at)
                VALUES (nextval('ledger.ledger_entry_id_seq'), ?, ?, 1000000, ?, ?, 'EUR', 0, now())""")) {
            insert.setObject(1, transfer);
            insert.setObject(2, account.id());
            insert.setString(3, direction);
            insert.setLong(4, amountMinor);
            insert.executeUpdate();
        }
    }
}
