package io.github.gurmilansdev.bankingsim.analytics.persistence;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The aggregations of the reports, in SQL on the projection. Every period is a range of
 * {@code booked_on}, the day in the Italian calendar decided when the row was written: no time zone
 * arithmetic happens here, so a movement at 23:30 UTC on 31 October counts in November everywhere.
 *
 * <p>Transfers between the user's own accounts ({@code internal}) are neither spending nor income.
 * Amounts are net: a reversal is a negative row of the original's direction and category (DI-28).
 */
@Repository
public class ReportQueries {

    private final JdbcClient jdbc;

    ReportQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Money out by category over [from, to), optionally on one account. A null category is "OTHER". */
    public List<CategoryTotal> spendingByCategory(UUID userId, @Nullable UUID accountId, String currency, LocalDate from,
            LocalDate to) {
        return jdbc.sql("""
                SELECT coalesce(category, 'OTHER') AS category, sum(amount_minor) AS total, count(*) AS movements
                FROM analytics.movement
                WHERE user_id = :user AND currency = :currency AND direction = 'DEBIT' AND NOT internal
                  AND booked_on >= :from AND booked_on < :to
                  AND (CAST(:account AS uuid) IS NULL OR account_id = :account)
                GROUP BY coalesce(category, 'OTHER')
                HAVING sum(amount_minor) <> 0
                ORDER BY total DESC, category""")
                .param("user", userId).param("account", accountId).param("currency", currency)
                .param("from", from).param("to", to)
                .query((row, number) -> new CategoryTotal(row.getString("category"), row.getLong("total"),
                        row.getLong("movements")))
                .list();
    }

    /** Money in and out per calendar month over [from, to); months without movements are absent. */
    public List<MonthTotal> cashflowByMonth(UUID userId, String currency, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT date_trunc('month', booked_on)::date AS month,
                       coalesce(sum(amount_minor) FILTER (WHERE direction = 'CREDIT'), 0) AS inflow,
                       coalesce(sum(amount_minor) FILTER (WHERE direction = 'DEBIT'), 0) AS outflow
                FROM analytics.movement
                WHERE user_id = :user AND currency = :currency AND NOT internal
                  AND booked_on >= :from AND booked_on < :to
                GROUP BY 1
                ORDER BY 1""")
                .param("user", userId).param("currency", currency).param("from", from).param("to", to)
                .query((row, number) -> new MonthTotal(row.getObject("month", LocalDate.class), row.getLong("inflow"),
                        row.getLong("outflow")))
                .list();
    }

    public record CategoryTotal(String category, long amountMinor, long movementCount) {
    }

    public record MonthTotal(LocalDate month, long inflowMinor, long outflowMinor) {
    }
}
