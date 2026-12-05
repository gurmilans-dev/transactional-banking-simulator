package io.github.gurmilansdev.bankingsim.platform.outbox.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxEvent;
import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxHandler;
import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxWorker;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Delivers the events of the outbox, following DI-21 exactly:
 * <ol>
 *   <li><strong>One transaction per delivery.</strong> It takes the next due delivery with
 *       {@code FOR UPDATE SKIP LOCKED}, runs the handler, marks the delivery done, commits. The row lock
 *       lasts for the whole work, so no other worker can take the same delivery (RC-15); and the
 *       handler's writes and the mark are committed together, so the effect is applied once.</li>
 *   <li><strong>A failure is recorded after the rollback</strong>, in a new transaction, with an update
 *       conditional on the state and on the attempts this worker saw. If another worker completed the
 *       delivery in the meantime, the update finds no row and changes nothing (RC-27).</li>
 * </ol>
 * One delivery at a time: the worker never holds more than one connection.
 */
@Service
class OutboxWorkerService implements OutboxWorker {

    private static final Logger log = LoggerFactory.getLogger(OutboxWorkerService.class);

    private static final int ERROR_LIMIT = 500;

    private enum Outcome {
        DONE, FAILED, NOTHING_DUE
    }

    /** A delivery this worker took, with the failed attempts it had when taken. */
    record Taken(long deliveryId, int attempts) {
    }

    private final JdbcClient jdbc;

    private final OutboxHandlers handlers;

    private final OutboxProperties properties;

    private final Clock clock;

    private final TransactionTemplate transaction;

    private final TransactionTemplate mandatory;

    private final OutboxMetrics metrics;

    OutboxWorkerService(JdbcClient jdbc, OutboxHandlers handlers, OutboxProperties properties, Clock clock,
            OutboxMetrics metrics, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.handlers = handlers;
        this.properties = properties;
        this.clock = clock;
        this.metrics = metrics;
        this.transaction = new TransactionTemplate(transactionManager);
        this.mandatory = new TransactionTemplate(transactionManager);
        this.mandatory.setPropagationBehavior(TransactionDefinition.PROPAGATION_MANDATORY);
    }

    @Override
    public int drain() {
        int done = 0;
        int attempted = 0;
        boolean progress = true;
        // Round robin over the handlers, so a consumer with a long queue does not starve the others.
        // Failures count towards the size of the run too: whatever goes wrong, a run ends.
        while (progress && attempted < properties.batchSize()) {
            progress = false;
            for (OutboxHandler handler : handlers.all()) {
                Outcome outcome = deliverNext(handler);
                if (outcome == Outcome.DONE) {
                    done++;
                }
                if (outcome != Outcome.NOTHING_DUE) {
                    // A failed delivery is rescheduled in the future: it is not found again in this run.
                    attempted++;
                    progress = true;
                }
            }
        }
        return done;
    }

    @Override
    public void pauseHandlerForThisTransaction(String handlerName) {
        // Exclusive, until the caller's transaction ends: it waits for the delivery in progress, which
        // holds the same lock in shared mode, and makes the worker skip this handler meanwhile.
        mandatory.executeWithoutResult(status -> jdbc
                .sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", OutboxHandlers.lockKey(handlerName))
                .query().singleValue());
    }

    private Outcome deliverNext(OutboxHandler handler) {
        // Filled as soon as a delivery is taken: after a rollback it says which one failed.
        Taken[] taken = new Taken[1];
        // When the event occurred and when it was delivered, for the lag recorded after the commit.
        Instant[] times = new Instant[2];
        try {
            Boolean delivered = transaction.execute(status -> {
                boundWaits();
                if (!sharedHandlerLock(handler.name())) {
                    return false; // what the handler maintains is being rebuilt: skip, count no attempt
                }
                Instant now = clock.instant();
                Optional<Taken> next = take(handler.name(), now);
                if (next.isEmpty()) {
                    return false;
                }
                taken[0] = next.get();
                OutboxEvent event = eventOf(next.get().deliveryId());
                handler.handle(event);
                jdbc.sql("""
                        UPDATE platform.outbox_delivery SET status = 'DONE', processed_at = :now
                        WHERE id = :id""")
                        .param("id", next.get().deliveryId()).param("now", Timestamp.from(now))
                        .update();
                // NFR-P4: how long the event waited, visible in the log of every delivery.
                log.atDebug().addKeyValue("handler", handler.name()).addKeyValue("eventType", event.eventType())
                        .addKeyValue("lagMs", Duration.between(event.occurredAt(), now).toMillis())
                        .log("Outbox delivery completed");
                times[0] = event.occurredAt();
                times[1] = now;
                return true;
            });
            if (!Boolean.TRUE.equals(delivered)) {
                return Outcome.NOTHING_DUE;
            }
            // Committed: only now is the delivery done.
            metrics.delivered(handler.name(), times[0], times[1]);
            return Outcome.DONE;
        }
        catch (RuntimeException ex) {
            if (taken[0] == null) {
                throw ex; // not a handler failure: the worker itself could not read the queue
            }
            recordFailure(handler, taken[0], ex);
            return Outcome.FAILED;
        }
    }

    /**
     * Bounds every wait of this delivery (architecture §10.3): a handler blocked on a lock, or a statement
     * that never ends, makes the delivery fail and be retried, instead of stopping the worker for good.
     * {@code set_config(…, true)} is {@code SET LOCAL}: it lasts until the end of the transaction.
     */
    private void boundWaits() {
        jdbc.sql("SELECT set_config('lock_timeout', :lock, true), set_config('statement_timeout', :statement, true)")
                .param("lock", properties.lockTimeout().toMillis() + "ms")
                .param("statement", properties.statementTimeout().toMillis() + "ms")
                .query().singleRow();
    }

    private boolean sharedHandlerLock(String handlerName) {
        return Boolean.TRUE.equals(jdbc.sql("SELECT pg_try_advisory_xact_lock_shared(hashtextextended(:key, 0))")
                .param("key", OutboxHandlers.lockKey(handlerName))
                .query(Boolean.class).single());
    }

    /** The next due delivery of the handler, locked: one another worker has locked is skipped, not awaited. */
    private Optional<Taken> take(String handlerName, Instant now) {
        return jdbc.sql("""
                SELECT id, attempts FROM platform.outbox_delivery
                WHERE handler = :handler AND status = 'PENDING' AND next_attempt_at <= :now
                ORDER BY next_attempt_at, id
                LIMIT 1
                FOR UPDATE SKIP LOCKED""")
                .param("handler", handlerName).param("now", Timestamp.from(now))
                .query((row, number) -> new Taken(row.getLong("id"), row.getInt("attempts")))
                .optional();
    }

    private OutboxEvent eventOf(long deliveryId) {
        return jdbc.sql("""
                SELECT e.id, e.event_type, e.schema_version, e.aggregate_type, e.aggregate_id, e.payload::text AS payload,
                       e.occurred_at, e.request_id
                FROM platform.outbox_delivery d JOIN platform.outbox_event e ON e.id = d.event_id
                WHERE d.id = :id""")
                .param("id", deliveryId)
                .query((row, number) -> new OutboxEvent(row.getObject("id", UUID.class), row.getString("event_type"),
                        row.getInt("schema_version"), row.getString("aggregate_type"),
                        row.getObject("aggregate_id", UUID.class), row.getString("payload"),
                        row.getTimestamp("occurred_at").toInstant(), row.getString("request_id")))
                .single();
    }

    /**
     * After the rollback, in a new transaction. Conditional on {@code PENDING} and on the attempts seen:
     * if another worker handled the delivery meanwhile, no row matches, and a completed delivery can
     * never be put back in the queue (RC-27).
     */
    boolean recordFailure(OutboxHandler handler, Taken taken, RuntimeException failure) {
        int attempts = taken.attempts() + 1;
        boolean dead = attempts >= properties.maxAttempts();
        Instant now = clock.instant();
        boolean recorded;
        try {
            recorded = Boolean.TRUE.equals(transaction.execute(status -> {
                boundWaits();
                return jdbc.sql("""
                        UPDATE platform.outbox_delivery
                        SET attempts = :attempts, status = :status, next_attempt_at = :next, last_error = :error
                        WHERE id = :id AND status = 'PENDING' AND attempts = :seen""")
                        .param("id", taken.deliveryId()).param("seen", taken.attempts()).param("attempts", attempts)
                        .param("status", dead ? "DEAD" : "PENDING")
                        .param("next", Timestamp.from(now.plus(properties.backoffAfter(attempts))))
                        .param("error", describe(failure))
                        .update() == 1;
            }));
        }
        catch (DataAccessException ex) {
            // The row is held by another worker for longer than the lock timeout, or the database is gone.
            // Nothing is lost: the delivery is still PENDING with the attempts it had, and will be taken again.
            log.atWarn().addKeyValue("handler", handler.name()).addKeyValue("deliveryId", taken.deliveryId())
                    .log("Could not record the failure of an outbox delivery: {}", describe(ex));
            return false;
        }
        if (recorded) {
            metrics.failed(handler.name(), dead);
        }
        if (!recorded) {
            log.atInfo().addKeyValue("handler", handler.name()).addKeyValue("deliveryId", taken.deliveryId())
                    .log("Outbox delivery failed here but was handled elsewhere: nothing recorded");
        }
        else if (dead) {
            log.atError().addKeyValue("handler", handler.name()).addKeyValue("deliveryId", taken.deliveryId())
                    .setCause(failure).log("Outbox delivery is DEAD after {} attempts", attempts);
        }
        else {
            log.atWarn().addKeyValue("handler", handler.name()).addKeyValue("deliveryId", taken.deliveryId())
                    .addKeyValue("attempts", attempts).log("Outbox delivery failed, will retry: {}", describe(failure));
        }
        return recorded;
    }

    private static String describe(@Nullable Throwable failure) {
        String text = failure == null ? "unknown" : failure.getClass().getSimpleName() + ": " + failure.getMessage();
        return text.length() <= ERROR_LIMIT ? text : text.substring(0, ERROR_LIMIT);
    }
}
