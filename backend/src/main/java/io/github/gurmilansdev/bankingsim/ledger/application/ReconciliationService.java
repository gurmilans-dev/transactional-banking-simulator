package io.github.gurmilansdev.bankingsim.ledger.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.ledger.LedgerReconciliationApi;
import io.github.gurmilansdev.bankingsim.ledger.persistence.ReconciliationQueries;
import io.github.gurmilansdev.bankingsim.shared.Uuids;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reconciliation (domain model §7.2): the four checks in one read-only {@code REPEATABLE READ}
 * transaction, a single snapshot; then the run is recorded in its own transaction. It never
 * corrects anything: a failure is for an operator to investigate.
 */
@Service
class ReconciliationService implements LedgerReconciliationApi {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    private final ReconciliationQueries queries;

    private final JdbcClient jdbc;

    private final JsonMapper json;

    private final Clock clock;

    private final TransactionTemplate snapshot;

    private final TransactionTemplate write;

    private final LedgerMetrics metrics;

    ReconciliationService(ReconciliationQueries queries, JdbcClient jdbc, JsonMapper json, Clock clock,
            LedgerMetrics metrics, PlatformTransactionManager transactionManager) {
        this.queries = queries;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.metrics = metrics;
        this.snapshot = new TransactionTemplate(transactionManager);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.snapshot.setReadOnly(true);
        this.write = new TransactionTemplate(transactionManager);
    }

    @Override
    public Report reconcile(String triggeredBy) {
        Instant startedAt = clock.instant();
        Snapshot result = Objects.requireNonNull(
                snapshot.execute(status -> new Snapshot(queries.countAccounts(), queries.mismatches())));
        Status status = result.mismatches().isEmpty() ? Status.PASSED : Status.FAILED;
        UUID runId = Uuids.v7(startedAt);

        write.executeWithoutResult(tx -> jdbc.sql("""
                INSERT INTO ledger.reconciliation_run
                    (id, started_at, finished_at, status, accounts_checked, mismatch_count, details, triggered_by)
                VALUES (:id, :startedAt, :finishedAt, :status, :accounts, :mismatches, CAST(:details AS jsonb), :triggeredBy)
                """)
                .param("id", runId)
                .param("startedAt", java.sql.Timestamp.from(startedAt))
                .param("finishedAt", java.sql.Timestamp.from(clock.instant()))
                .param("status", status.name())
                .param("accounts", result.accountsChecked())
                .param("mismatches", result.mismatches().size())
                .param("details", json.writeValueAsString(result.mismatches()))
                .param("triggeredBy", triggeredBy)
                .update());
        metrics.reconciled(status.name());

        if (status == Status.FAILED) {
            log.error("Reconciliation {} FAILED with {} mismatch(es): {}", runId, result.mismatches().size(),
                    result.mismatches());
        }
        return new Report(runId, status, result.accountsChecked(), result.mismatches());
    }

    private record Snapshot(int accountsChecked, List<Mismatch> mismatches) {
    }
}
