package io.github.gurmilansdev.bankingsim.ledger.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.ledger.PostedEntry;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Reads for the API: no lock, MVCC gives each query a consistent view (domain model §8.3).
 * The statement is paginated by entry sequence, a stable set even while new movements arrive (RC-20).
 */
@Repository
public class LedgerReadQueries {

    private final JdbcClient jdbc;

    LedgerReadQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The movements of an account with a sequence below {@code beforeSeq}, newest first, optionally
     * of one direction and of a period (API specification §5). The conditions are added only when a
     * filter is present: the unfiltered statement stays the plain range scan of its index (DI-30).
     */
    public List<MovementRow> movements(UUID accountId, long beforeSeq, int limit, MovementFilter filter) {
        StringBuilder conditions = new StringBuilder();
        if (filter.direction() != null) {
            conditions.append(" AND e.direction = :direction");
        }
        if (filter.from() != null) {
            conditions.append(" AND e.posted_at >= :from");
        }
        if (filter.toExclusive() != null) {
            conditions.append(" AND e.posted_at < :to");
        }
        JdbcClient.StatementSpec statement = jdbc.sql("""
                SELECT e.account_seq, e.transfer_id, t.type, e.direction, e.amount_minor, e.currency,
                       e.balance_after_minor, t.description, t.category, e.posted_at,
                       cp.account_number AS cp_number, cp.display_name AS cp_name, cp.owner_user_id AS cp_owner
                FROM ledger.ledger_entry e
                JOIN ledger.transfer t ON t.id = e.transfer_id
                JOIN ledger.account cp ON cp.id = CASE WHEN e.direction = 'DEBIT'
                                                       THEN t.destination_account_id ELSE t.source_account_id END
                WHERE e.account_id = :account AND e.account_seq < :before""" + conditions + """

                ORDER BY e.account_seq DESC
                LIMIT :limit""")
                .param("account", accountId).param("before", beforeSeq).param("limit", limit);
        if (filter.direction() != null) {
            statement = statement.param("direction", filter.direction());
        }
        if (filter.from() != null) {
            statement = statement.param("from", Timestamp.from(filter.from()));
        }
        if (filter.toExclusive() != null) {
            statement = statement.param("to", Timestamp.from(filter.toExclusive()));
        }
        return statement
                .query((row, number) -> new MovementRow(row.getLong("account_seq"),
                        row.getObject("transfer_id", UUID.class), row.getString("type"), row.getString("direction"),
                        row.getLong("amount_minor"), row.getString("currency"), row.getLong("balance_after_minor"),
                        row.getString("description"), row.getString("category"),
                        row.getTimestamp("posted_at").toInstant(),
                        new Party(row.getString("cp_number"), row.getString("cp_name"),
                                row.getObject("cp_owner", UUID.class))))
                .list();
    }

    /** A block of entries after an identifier, in order, with the owners of both sides (DI-27). */
    public List<PostedEntry> entriesAfter(long afterEntryId, int limit) {
        return jdbc.sql("""
                SELECT e.id, e.account_id, a.owner_user_id AS owner, cp.owner_user_id AS cp_owner, e.transfer_id, t.type,
                       e.direction, e.amount_minor, e.currency, t.category, t.reverses_transfer_id, e.posted_at
                FROM ledger.ledger_entry e
                JOIN ledger.transfer t ON t.id = e.transfer_id
                JOIN ledger.account a ON a.id = e.account_id
                JOIN ledger.account cp ON cp.id = CASE WHEN e.direction = 'DEBIT'
                                                       THEN t.destination_account_id ELSE t.source_account_id END
                WHERE e.id > :after
                ORDER BY e.id
                LIMIT :limit""")
                .param("after", afterEntryId).param("limit", limit)
                .query((row, number) -> new PostedEntry(row.getLong("id"), row.getObject("account_id", UUID.class),
                        row.getObject("owner", UUID.class), row.getObject("cp_owner", UUID.class),
                        row.getObject("transfer_id", UUID.class), row.getString("type"), row.getString("direction"),
                        row.getLong("amount_minor"), row.getString("currency"), row.getString("category"),
                        row.getObject("reverses_transfer_id", UUID.class), row.getTimestamp("posted_at").toInstant()))
                .list();
    }

    public Optional<TransferRow> transfer(UUID transferId) {
        return jdbc.sql("""
                SELECT t.id, t.type, t.amount_minor, t.currency, t.description, t.category, t.posted_at,
                       t.reverses_transfer_id,
                       s.account_number AS s_number, s.display_name AS s_name, s.owner_user_id AS s_owner,
                       d.account_number AS d_number, d.display_name AS d_name, d.owner_user_id AS d_owner
                FROM ledger.transfer t
                JOIN ledger.account s ON s.id = t.source_account_id
                JOIN ledger.account d ON d.id = t.destination_account_id
                WHERE t.id = :id""")
                .param("id", transferId)
                .query(LedgerReadQueries::transferRow)
                .optional();
    }

    public Optional<PayeeRow> payee(String accountNumber) {
        return jdbc.sql("""
                SELECT account_number, display_name, owner_user_id, currency, accepts_customer_transfers, status
                FROM ledger.account WHERE account_number = :number""")
                .param("number", accountNumber)
                .query((row, number) -> new PayeeRow(new Party(row.getString("account_number"),
                        row.getString("display_name"), row.getObject("owner_user_id", UUID.class)),
                        row.getString("currency"),
                        row.getBoolean("accepts_customer_transfers") && "ACTIVE".equals(row.getString("status"))))
                .optional();
    }

    private static TransferRow transferRow(ResultSet row, int number) throws SQLException {
        return new TransferRow(row.getObject("id", UUID.class), row.getString("type"), row.getLong("amount_minor"),
                row.getString("currency"), row.getString("description"), row.getString("category"),
                row.getTimestamp("posted_at").toInstant(), row.getObject("reverses_transfer_id", UUID.class),
                new Party(row.getString("s_number"), row.getString("s_name"), row.getObject("s_owner", UUID.class)),
                new Party(row.getString("d_number"), row.getString("d_name"), row.getObject("d_owner", UUID.class)));
    }

    /**
     * An account as a party of a transfer: its number, its own name, and its owner (none for system
     * accounts). The holder's name is not here: it belongs to identity (DI-33).
     */
    public record Party(String accountNumber, String displayName, @Nullable UUID ownerUserId) {
    }

    /** The filters of the statement; {@code null} means "not filtered". The period is half-open. */
    public record MovementFilter(@Nullable String direction, @Nullable Instant from, @Nullable Instant toExclusive) {

        public static final MovementFilter NONE = new MovementFilter(null, null, null);
    }

    public record MovementRow(long sequence, UUID transferId, String type, String direction, long amountMinor,
            String currency, long balanceAfterMinor, @Nullable String description, @Nullable String category,
            Instant postedAt, Party counterparty) {
    }

    public record TransferRow(UUID id, String type, long amountMinor, String currency, @Nullable String description,
            @Nullable String category, Instant postedAt, @Nullable UUID reversesTransferId, Party source,
            Party destination) {
    }

    public record PayeeRow(Party account, String currency, boolean canReceive) {
    }
}
