package io.github.gurmilansdev.bankingsim.ledger;

import static io.github.gurmilansdev.bankingsim.ledger.LedgerFixtures.euros;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestClock;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The event of a posted transfer (DI-22, INV-17): published in the transaction of the posting, with
 * exactly the JSON of version 1. This test is the contract: a change that breaks it breaks every
 * consumer, and needs a new schema version instead.
 */
@IntegrationTest
class LedgerEventsIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private LedgerAccountsApi accounts;

    @Autowired
    private LedgerPostingApi posting;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private TestDatabase database;

    @Autowired
    private TestClock clock;

    private LedgerFixtures ledger;

    @BeforeEach
    void fixtures() {
        ledger = new LedgerFixtures(accounts, posting, database);
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void aPostedTransferPublishesExactlyTheJsonOfVersionOne() throws SQLException {
        AccountSummary source = ledger.fundedAccount(10_000);
        AccountSummary destination = ledger.fundedAccount(0);
        clock.fixAt(Instant.parse("2026-11-17T08:30:00.123Z"));

        PostedTransfer transfer = posting.post(new PostingCommand.CustomerTransfer(source.ownerUserId(), source.id(),
                destination.accountNumber(), euros(2_500), "Cena di sabato", "DINING", Channel.WEB));

        List<String[]> events = events(transfer.id());
        assertThat(events).hasSize(1);
        assertThat(events.getFirst()[0]).isEqualTo("TransferPosted/1/TRANSFER");
        List<Long> entryIds = entryIds(transfer.id());
        JsonNode expected = JSON.readTree("""
                {
                  "transferId": "%s",
                  "type": "TRANSFER",
                  "source": { "accountId": "%s", "ownerUserId": "%s" },
                  "destination": { "accountId": "%s", "ownerUserId": "%s" },
                  "amountMinor": 2500,
                  "currency": "EUR",
                  "category": "DINING",
                  "description": "Cena di sabato",
                  "reversesTransferId": null,
                  "postedAt": "2026-11-17T08:30:00.123Z",
                  "channel": "WEB",
                  "initiatedByUserId": "%s",
                  "entries": [
                    { "entryId": %d, "accountId": "%s", "direction": "DEBIT", "accountSeq": 2 },
                    { "entryId": %d, "accountId": "%s", "direction": "CREDIT", "accountSeq": 1 }
                  ]
                }""".formatted(transfer.id(), source.id(), source.ownerUserId(), destination.id(),
                destination.ownerUserId(), source.ownerUserId(), entryIds.get(0), source.id(), entryIds.get(1),
                destination.id()));
        assertThat(JSON.readTree(events.getFirst()[1])).isEqualTo(expected);
    }

    @Test
    void aDepositNamesTheWorldAccountWithoutAnOwner() throws SQLException {
        AccountSummary account = ledger.fundedAccount(0);

        PostedTransfer deposit = posting.post(
                new PostingCommand.Deposit(account.id(), euros(5_000), Channel.OPERATOR, null, "Stipendio", null));

        JsonNode payload = JSON.readTree(events(deposit.id()).getFirst()[1]);
        assertThat(payload.path("type").asString()).isEqualTo("DEPOSIT");
        assertThat(payload.path("source").path("ownerUserId").isNull()).as("a system account has no owner").isTrue();
        assertThat(payload.path("destination").path("ownerUserId").asString()).isEqualTo(account.ownerUserId().toString());
        assertThat(payload.path("initiatedByUserId").isNull()).isTrue();
    }

    @Test
    void aPostingThatIsRolledBackPublishesNoEvent() {
        // INV-17: the event is in the transaction of the fact. No fact, no event.
        AccountSummary account = ledger.fundedAccount(0);
        long before = ledger.count("SELECT count(*) FROM platform.outbox_event e WHERE e.payload -> 'destination' ->> 'accountId' = ?",
                account.id().toString());
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            posting.post(new PostingCommand.Deposit(account.id(), euros(1_000), Channel.OPERATOR, null, "undone", null));
            throw new IllegalStateException("something fails later in the same transaction");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(ledger.count("SELECT count(*) FROM platform.outbox_event e WHERE e.payload -> 'destination' ->> 'accountId' = ?",
                account.id().toString())).isEqualTo(before);
        assertThat(ledger.balance(account)).isZero();
    }

    @Test
    void aRefusedTransferPublishesNoEvent() {
        AccountSummary source = ledger.fundedAccount(100);
        AccountSummary destination = ledger.fundedAccount(0);

        assertThatThrownBy(() -> ledger.transfer(source, destination, 5_000)).isInstanceOf(RuntimeException.class);

        assertThat(ledger.count("SELECT count(*) FROM platform.outbox_event e WHERE e.payload -> 'source' ->> 'accountId' = ?",
                source.id().toString())).isZero();
    }

    /** "type/version/aggregateType" and the payload of the events about a transfer. */
    private List<String[]> events(UUID transferId) throws SQLException {
        try (Connection app = database.connectAsApp();
                PreparedStatement query = app.prepareStatement("""
                        SELECT event_type || '/' || schema_version || '/' || aggregate_type, payload::text
                        FROM platform.outbox_event WHERE aggregate_id = ?""")) {
            query.setObject(1, transferId);
            List<String[]> events = new ArrayList<>();
            try (ResultSet row = query.executeQuery()) {
                while (row.next()) {
                    events.add(new String[] { row.getString(1), row.getString(2) });
                }
            }
            return events;
        }
    }

    /** The identifiers of the debit and of the credit of a transfer, in that order. */
    private List<Long> entryIds(UUID transferId) throws SQLException {
        try (Connection app = database.connectAsApp();
                PreparedStatement query = app.prepareStatement(
                        "SELECT id FROM ledger.ledger_entry WHERE transfer_id = ? ORDER BY direction DESC")) {
            query.setObject(1, transferId);
            List<Long> ids = new ArrayList<>();
            try (ResultSet row = query.executeQuery()) {
                while (row.next()) {
                    ids.add(row.getLong(1));
                }
            }
            return ids;
        }
    }
}
