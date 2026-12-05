package io.github.gurmilansdev.bankingsim.analytics.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The rows of the projection: written by the consumer of the events and by the rebuild. */
@Repository
public class MovementStore {

    private final JdbcClient jdbc;

    MovementStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Inserts the movement of a ledger entry, unless it is already there: the entry identifier is the
     * primary key, so an event delivered twice, or after a rebuild, changes nothing.
     *
     * @return whether a row was inserted
     */
    public boolean insertIfAbsent(Movement movement) {
        return jdbc.sql("""
                INSERT INTO analytics.movement (entry_id, user_id, account_id, transfer_id, direction, amount_minor,
                                                currency, category, internal, booked_at, booked_on)
                VALUES (:entry, :user, :account, :transfer, :direction, :amount, :currency, :category, :internal,
                        :bookedAt, :bookedOn)
                ON CONFLICT (entry_id) DO NOTHING""")
                .param("entry", movement.entryId()).param("user", movement.userId()).param("account", movement.accountId())
                .param("transfer", movement.transferId()).param("direction", movement.direction())
                .param("amount", movement.amountMinor()).param("currency", movement.currency())
                .param("category", movement.category()).param("internal", movement.internal())
                .param("bookedAt", Timestamp.from(movement.bookedAt())).param("bookedOn", movement.bookedOn())
                .update() == 1;
    }

    /** The movement of a transfer on an account: what a reversal of that transfer undoes. */
    public Optional<Movement> find(UUID transferId, UUID accountId) {
        return jdbc.sql("""
                SELECT entry_id, user_id, account_id, transfer_id, direction, amount_minor, currency, category,
                       internal, booked_at, booked_on
                FROM analytics.movement WHERE transfer_id = :transfer AND account_id = :account""")
                .param("transfer", transferId).param("account", accountId)
                .query((row, number) -> new Movement(row.getLong("entry_id"), row.getObject("user_id", UUID.class),
                        row.getObject("account_id", UUID.class), row.getObject("transfer_id", UUID.class),
                        row.getString("direction"), row.getLong("amount_minor"), row.getString("currency"),
                        row.getString("category"), row.getBoolean("internal"),
                        row.getTimestamp("booked_at").toInstant(), row.getObject("booked_on", LocalDate.class)))
                .optional();
    }

    /** Empties the projection: only the rebuild does it, with the consumer paused. */
    public int deleteAll() {
        return jdbc.sql("DELETE FROM analytics.movement").update();
    }

    public long count() {
        return jdbc.sql("SELECT count(*) FROM analytics.movement").query(Long.class).single();
    }

    public record Movement(long entryId, UUID userId, UUID accountId, UUID transferId, String direction,
            long amountMinor, String currency, @Nullable String category, boolean internal, Instant bookedAt,
            LocalDate bookedOn) {
    }
}
