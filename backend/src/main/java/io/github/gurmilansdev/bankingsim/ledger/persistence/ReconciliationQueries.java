package io.github.gurmilansdev.bankingsim.ledger.persistence;

import java.util.ArrayList;
import java.util.List;

import io.github.gurmilansdev.bankingsim.ledger.LedgerReconciliationApi.Mismatch;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The four checks of the reconciliation (domain model §7.2), as SQL. They must run in one
 * {@code REPEATABLE READ} transaction: every query then sees the same snapshot, and transfers
 * committed between two queries cannot produce false mismatches (RC-21).
 */
@Repository
public class ReconciliationQueries {

    /** 1. The balance of each account equals the signed sum of its entries (INV-03). */
    private static final String BALANCE_VERSUS_ENTRIES = """
            SELECT a.id::text AS subject, a.balance_minor AS found,
                   coalesce(sum(CASE e.direction WHEN 'CREDIT' THEN e.amount_minor ELSE -e.amount_minor END), 0)
                       AS expected
            FROM ledger.account a
            LEFT JOIN ledger.ledger_entry e ON e.account_id = a.id
            GROUP BY a.id, a.balance_minor
            HAVING a.balance_minor
                   <> coalesce(sum(CASE e.direction WHEN 'CREDIT' THEN e.amount_minor ELSE -e.amount_minor END), 0)
            """;

    /** 2a. The sequence and balance of each account equal those of its last entry (INV-05). */
    private static final String ACCOUNT_VERSUS_LAST_ENTRY = """
            SELECT a.id::text AS subject,
                   'seq=' || a.entry_seq || ' balance=' || a.balance_minor AS found,
                   'seq=' || coalesce(last.account_seq, 0) || ' balance=' || coalesce(last.balance_after_minor, 0)
                       AS expected
            FROM ledger.account a
            LEFT JOIN LATERAL (
                SELECT e.account_seq, e.balance_after_minor
                FROM ledger.ledger_entry e
                WHERE e.account_id = a.id
                ORDER BY e.account_seq DESC
                LIMIT 1) last ON true
            WHERE a.entry_seq <> coalesce(last.account_seq, 0)
               OR a.balance_minor <> coalesce(last.balance_after_minor, 0)
            """;

    /** 2b. Entries 1, 2, 3… without gaps, each balance the previous one plus or minus its amount (INV-05). */
    private static final String RUNNING_BALANCE_CHAIN = """
            SELECT chain.account_id::text || '#' || chain.account_seq AS subject,
                   'seq=' || chain.account_seq || ' balance=' || chain.balance_after_minor AS found,
                   'seq=' || (chain.previous_seq + 1) || ' balance=' || (chain.previous_balance + chain.delta) AS expected
            FROM (
                SELECT e.account_id, e.account_seq, e.balance_after_minor,
                       lag(e.account_seq, 1, 0::bigint) OVER w AS previous_seq,
                       lag(e.balance_after_minor, 1, 0::bigint) OVER w AS previous_balance,
                       CASE e.direction WHEN 'CREDIT' THEN e.amount_minor ELSE -e.amount_minor END AS delta
                FROM ledger.ledger_entry e
                WINDOW w AS (PARTITION BY e.account_id ORDER BY e.account_seq)) chain
            WHERE chain.account_seq <> chain.previous_seq + 1
               OR chain.balance_after_minor <> chain.previous_balance + chain.delta
            """;

    /** 3. Each transfer has exactly two entries, coherent with it (INV-01, second line of defence). */
    private static final String TRANSFER_ENTRIES = """
            SELECT t.id::text AS subject,
                   count(e.id) || ' entries' AS found,
                   '1 DEBIT on the source and 1 CREDIT on the destination, same amount and currency' AS expected
            FROM ledger.transfer t
            LEFT JOIN ledger.ledger_entry e ON e.transfer_id = t.id
            GROUP BY t.id
            HAVING count(e.id) <> 2
                OR count(*) FILTER (WHERE e.direction = 'DEBIT' AND e.account_id = t.source_account_id
                                    AND e.amount_minor = t.amount_minor AND e.currency = t.currency) <> 1
                OR count(*) FILTER (WHERE e.direction = 'CREDIT' AND e.account_id = t.destination_account_id
                                    AND e.amount_minor = t.amount_minor AND e.currency = t.currency) <> 1
            """;

    /** 4. For each currency, the balances of all accounts sum to zero (INV-02). */
    private static final String CURRENCY_SUMS = """
            SELECT currency AS subject, sum(balance_minor)::text AS found, '0' AS expected
            FROM ledger.account
            GROUP BY currency
            HAVING sum(balance_minor) <> 0
            """;

    private final JdbcClient jdbc;

    ReconciliationQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public int countAccounts() {
        return jdbc.sql("SELECT count(*) FROM ledger.account").query(Integer.class).single();
    }

    public List<Mismatch> mismatches() {
        List<Mismatch> mismatches = new ArrayList<>();
        mismatches.addAll(run("BALANCE_EQUALS_ENTRIES", BALANCE_VERSUS_ENTRIES));
        mismatches.addAll(run("ACCOUNT_MATCHES_LAST_ENTRY", ACCOUNT_VERSUS_LAST_ENTRY));
        mismatches.addAll(run("RUNNING_BALANCE_CHAIN", RUNNING_BALANCE_CHAIN));
        mismatches.addAll(run("TRANSFER_HAS_TWO_COHERENT_ENTRIES", TRANSFER_ENTRIES));
        mismatches.addAll(run("CURRENCY_SUMS_TO_ZERO", CURRENCY_SUMS));
        return mismatches;
    }

    private List<Mismatch> run(String check, String sql) {
        return jdbc.sql(sql)
                .query((row, number) -> new Mismatch(check, row.getString("subject"), row.getString("expected"),
                        row.getString("found")))
                .list();
    }
}
