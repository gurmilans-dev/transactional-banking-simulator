package io.github.gurmilansdev.bankingsim.analytics.application;

import java.util.List;
import java.util.Objects;

import io.github.gurmilansdev.bankingsim.analytics.application.MovementProjector.EntryFact;
import io.github.gurmilansdev.bankingsim.analytics.persistence.MovementStore;
import io.github.gurmilansdev.bankingsim.ledger.LedgerEntriesApi;
import io.github.gurmilansdev.bankingsim.ledger.PostedEntry;
import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxWorker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Rebuilds the projection from the ledger (FR-OP-05, DI-27): deletes it and recomputes it, in one
 * transaction, with the consumer of the events paused for its length.
 *
 * <ul>
 *   <li>The pause waits for the delivery in progress, and keeps the worker away from the projection
 *       until the commit: nothing the consumer writes can slip in between the delete and the recompute.</li>
 *   <li>{@code REPEATABLE READ}: the whole recompute reads one snapshot of the ledger. An entry
 *       committed after the snapshot has a delivery committed with it, which the worker applies after
 *       the pause; one already in the snapshot is recomputed here and its event, if still pending,
 *       inserts nothing (the entry identifier is the key).</li>
 *   <li>The ledger is read through its API, block by block (DI-27, option a), and each entry goes
 *       through the same projector as the events: a rebuilt projection equals the incremental one.</li>
 * </ul>
 * Not yet a durable job (DI-24): if the process stops halfway, the transaction is rolled back and the
 * projection is as it was before.
 */
@Service
public class ProjectionRebuild {

    private static final Logger log = LoggerFactory.getLogger(ProjectionRebuild.class);

    private static final int BLOCK = 1_000;

    private final LedgerEntriesApi ledger;

    private final MovementStore movements;

    private final MovementProjector projector;

    private final OutboxWorker worker;

    private final TransactionTemplate transaction;

    private final TransactionTemplate readCommitted;

    ProjectionRebuild(LedgerEntriesApi ledger, MovementStore movements, MovementProjector projector, OutboxWorker worker,
            PlatformTransactionManager transactionManager) {
        this.ledger = ledger;
        this.movements = movements;
        this.projector = projector;
        this.worker = worker;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.readCommitted = new TransactionTemplate(transactionManager);
    }

    /** Rebuilds and returns the number of rows of the new projection. */
    public long rebuild() {
        return Objects.requireNonNull(transaction.execute(status -> {
            worker.pauseHandlerForThisTransaction(TransferPostedHandler.NAME);
            int removed = movements.deleteAll();
            long after = 0;
            long written = 0;
            List<PostedEntry> block;
            do {
                block = ledger.entriesAfter(after, BLOCK);
                for (PostedEntry entry : block) {
                    if (projector.project(fact(entry))) {
                        written++;
                    }
                    after = entry.entryId();
                }
            }
            while (block.size() == BLOCK);
            log.atInfo().addKeyValue("removed", removed).addKeyValue("written", written)
                    .log("Analytics projection rebuilt from the ledger");
            return written;
        }));
    }

    /**
     * Inserts the rows the projection is missing, and nothing else (DI-27): the entries posted before
     * the projection existed, whose events were never published. Safe while the consumer runs: both
     * insert only absent rows, keyed by the entry identifier. It does not correct a wrong row nor remove
     * an extraneous one: that is the rebuild's job.
     *
     * @return the number of rows inserted
     */
    public long backfill() {
        long after = 0;
        long written = 0;
        List<PostedEntry> block;
        do {
            List<PostedEntry> current = ledger.entriesAfter(after, BLOCK);
            block = current;
            // One short transaction per block: the consumer is never held up for long.
            written += Objects.requireNonNull(readCommitted.execute(status -> current.stream()
                    .filter(entry -> projector.project(fact(entry))).count()));
            if (!current.isEmpty()) {
                after = current.getLast().entryId();
            }
        }
        while (block.size() == BLOCK);
        if (written > 0) {
            log.atInfo().addKeyValue("written", written).log("Analytics projection backfilled from the ledger");
        }
        return written;
    }

    private static EntryFact fact(PostedEntry entry) {
        return new EntryFact(entry.entryId(), entry.accountId(), entry.ownerUserId(), entry.counterpartyOwnerUserId(),
                entry.transferId(), entry.transferType(), entry.direction(), entry.amountMinor(), entry.currency(),
                entry.category(), entry.reversesTransferId(), entry.postedAt());
    }
}
