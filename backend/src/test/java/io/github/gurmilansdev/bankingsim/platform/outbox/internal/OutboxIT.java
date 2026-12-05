package io.github.gurmilansdev.bankingsim.platform.outbox.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxEvent;
import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxPublisher;
import io.github.gurmilansdev.bankingsim.platform.outbox.internal.OutboxWorkerService.Taken;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.LockHolder;
import io.github.gurmilansdev.bankingsim.support.RecordingOutboxHandler;
import io.github.gurmilansdev.bankingsim.support.TestClock;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The transactional outbox and its worker (ADR-0007, DI-21), with the scheduled polling switched off:
 * each test calls the worker at the moment it chooses. The delivery states are read from a new
 * connection.
 */
@IntegrationTest
class OutboxIT {

    /** What the test handler reads from a payload; the events below carry more fields than these. */
    record Known(String name) {
    }

    @Autowired
    private OutboxPublisher publisher;

    @Autowired
    private OutboxWorkerService worker;

    @Autowired
    private RecordingOutboxHandler handler;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private TestDatabase database;

    @Autowired
    private TestClock clock;

    private TransactionTemplate transaction;

    @BeforeEach
    void emptyQueue() throws SQLException {
        transaction = new TransactionTemplate(transactionManager);
        // Other tests of the shared context leave deliveries behind: start from an idle queue. Some of them
        // wait for a retry, and would come due in the middle of a test that advances the clock: with the clock
        // at the latest due time, every one of them is delivered now.
        Optional<Instant> latestDue = latestPendingDueTime();
        latestDue.filter(due -> due.isAfter(clock.instant())).ifPresent(clock::fixAt);
        try {
            while (worker.drain() > 0) {
                // until nothing is due
            }
        }
        finally {
            clock.reset();
        }
        handler.reset();
    }

    @AfterEach
    void reset() {
        handler.reset();
        clock.reset();
    }

    @Test
    void anEventExistsOnlyIfItsTransactionCommits() throws SQLException {
        // INV-17
        UUID kept = UUID.randomUUID();
        UUID undone = UUID.randomUUID();

        publish(kept);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            publisher.publish(RecordingOutboxHandler.EVENT_TYPE, 1, "TEST", undone, Map.of("name", "undone"));
            throw new IllegalStateException("the business transaction fails after publishing");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(deliveries(kept)).containsExactly("PENDING/0");
        assertThat(count("SELECT count(*) FROM platform.outbox_event WHERE aggregate_id = ?", undone)).isZero();
        assertThat(deliveries(undone)).isEmpty();
    }

    @Test
    void publishingOutsideATransactionIsRefused() {
        assertThatThrownBy(() -> publisher.publish(RecordingOutboxHandler.EVENT_TYPE, 1, "TEST", UUID.randomUUID(), Map.of()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void aDeliveryIsHandledOnceAndMarkedDoneWithTheHandlersWork() throws SQLException {
        UUID aggregate = UUID.randomUUID();
        UUID eventId = publish(aggregate);

        assertThat(worker.drain()).isEqualTo(1);
        assertThat(worker.drain()).as("nothing left to deliver").isZero();

        assertThat(handler.received()).hasSize(1);
        OutboxEvent event = handler.received().getFirst();
        assertThat(event.id()).isEqualTo(eventId);
        assertThat(event.aggregateId()).isEqualTo(aggregate);
        assertThat(event.schemaVersion()).isEqualTo(1);
        assertThat(deliveries(aggregate)).containsExactly("DONE/0");
    }

    @Test
    void aConsumerIgnoresPayloadFieldsItDoesNotKnow() {
        // DI-22: a newer producer may add fields to the same schema version.
        UUID aggregate = UUID.randomUUID();
        transaction.executeWithoutResult(status -> publisher.publish(RecordingOutboxHandler.EVENT_TYPE, 1, "TEST", aggregate,
                Map.of("name", "known", "addedLater", Map.of("nested", 42), "alsoNew", List.of(1, 2))));
        List<Known> read = new ArrayList<>();
        handler.behave(event -> read.add(event.payload(Known.class)));

        assertThat(worker.drain()).isEqualTo(1);

        assertThat(read).containsExactly(new Known("known"));
    }

    @Test
    void aFailedDeliveryIsRolledBackAndRetriedLaterWithAGrowingWait() throws SQLException {
        UUID aggregate = UUID.randomUUID();
        publish(aggregate);
        handler.behave(event -> {
            throw new IllegalStateException("the consumer is broken");
        });

        assertThat(worker.drain()).isZero();
        assertThat(deliveries(aggregate)).containsExactly("PENDING/1");
        assertThat(lastError(aggregate)).contains("IllegalStateException", "the consumer is broken");
        assertThat(worker.drain()).as("not due yet: no second attempt at once").isZero();
        assertThat(deliveries(aggregate)).containsExactly("PENDING/1");

        // After the wait the consumer works again: the delivery completes, attempts stay as a record.
        handler.reset();
        clock.advance(Duration.ofSeconds(3));
        assertThat(worker.drain()).isEqualTo(1);
        assertThat(deliveries(aggregate)).containsExactly("DONE/1");
        assertThat(handler.received()).hasSize(1);
    }

    @Test
    void aConsumerThatAlwaysFailsEndsInDeadAfterTenAttempts() throws SQLException {
        // NFR-R2
        UUID aggregate = UUID.randomUUID();
        publish(aggregate);
        List<UUID> attempts = new ArrayList<>();
        handler.behave(event -> {
            attempts.add(event.id());
            throw new IllegalStateException("always");
        });

        for (int attempt = 1; attempt <= 12; attempt++) {
            worker.drain();
            clock.advance(Duration.ofMinutes(6)); // beyond the longest wait
        }

        assertThat(attempts).as("ten attempts, then no more").hasSize(10);
        assertThat(deliveries(aggregate)).containsExactly("DEAD/10");
    }

    @Test
    void twoWorkersOnTheSameQueueHandleEachDeliveryOnce() throws Exception {
        // RC-15: the row lock of a delivery lasts for the whole work of the worker that took it.
        List<UUID> aggregates = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            UUID aggregate = UUID.randomUUID();
            aggregates.add(aggregate);
            publish(aggregate);
        }
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> workers = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                workers.add(executor.submit(() -> {
                    start.await();
                    return worker.drain();
                }));
            }
            start.countDown();
            int done = 0;
            for (Future<Integer> each : workers) {
                done += each.get(30, TimeUnit.SECONDS);
            }
            assertThat(done).isEqualTo(40);
        }
        Map<UUID, Long> timesHandled = handler.received().stream()
                .collect(Collectors.groupingBy(OutboxEvent::aggregateId, Collectors.counting()));
        assertThat(timesHandled.keySet()).containsExactlyInAnyOrderElementsOf(aggregates);
        assertThat(timesHandled.values()).allMatch(times -> times == 1);
    }

    @Test
    void aDeliveryLockedByAnotherWorkerIsSkippedNotAwaited() throws Exception {
        // Forced: the test holds the row lock of the delivery, as a worker in the middle of it would.
        UUID aggregate = UUID.randomUUID();
        publish(aggregate);

        try (LockHolder otherWorker = LockHolder.rowLocks(database, """
                SELECT d.id FROM platform.outbox_delivery d JOIN platform.outbox_event e ON e.id = d.event_id
                WHERE e.aggregate_id = '%s' FOR UPDATE OF d""".formatted(aggregate))) {
            assertThat(worker.drain()).as("SKIP LOCKED: returns at once, without the delivery").isZero();
            assertThat(handler.received()).isEmpty();
            otherWorker.release();
        }
        assertThat(worker.drain()).isEqualTo(1);
        assertThat(deliveries(aggregate)).containsExactly("DONE/0");
    }

    @Test
    void aFailureRecordedAfterAnotherWorkerCompletedTheDeliveryChangesNothing() throws SQLException {
        // RC-27: worker A fails and, after its rollback, worker B takes the delivery and completes it.
        // A's record of the failure is conditional on PENDING and on the attempts A saw: it finds no row.
        UUID aggregate = UUID.randomUUID();
        publish(aggregate);
        long deliveryId = count("""
                SELECT d.id FROM platform.outbox_delivery d JOIN platform.outbox_event e ON e.id = d.event_id
                WHERE e.aggregate_id = ?""", aggregate);
        Taken seenByA = new Taken(deliveryId, 0);

        assertThat(worker.drain()).as("worker B completes it").isEqualTo(1);
        boolean recorded = worker.recordFailure(handler, seenByA, new IllegalStateException("A failed earlier"));

        assertThat(recorded).isFalse();
        assertThat(deliveries(aggregate)).as("a completed delivery never goes back to the queue").containsExactly("DONE/0");

        // The same guard when another worker has already recorded a failure: no attempt counted twice.
        UUID second = UUID.randomUUID();
        publish(second);
        long secondId = count("""
                SELECT d.id FROM platform.outbox_delivery d JOIN platform.outbox_event e ON e.id = d.event_id
                WHERE e.aggregate_id = ?""", second);
        assertThat(worker.recordFailure(handler, new Taken(secondId, 0), new IllegalStateException("first"))).isTrue();
        assertThat(worker.recordFailure(handler, new Taken(secondId, 0), new IllegalStateException("stale"))).isFalse();
        assertThat(deliveries(second)).containsExactly("PENDING/1");
    }

    @Test
    void aPausedConsumerIsSkippedWithoutCountingAttemptsAndResumesAfterwards() throws Exception {
        // DI-27: a rebuild pauses the handler for the length of its transaction.
        UUID aggregate = UUID.randomUUID();
        publish(aggregate);

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            transaction.executeWithoutResult(status -> {
                worker.pauseHandlerForThisTransaction(RecordingOutboxHandler.NAME);
                // From another thread, so on another connection: this one holds the pause.
                Future<Integer> drained = executor.submit(worker::drain);
                try {
                    assertThat(drained.get(10, TimeUnit.SECONDS)).isZero();
                }
                catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
                assertThat(handler.received()).isEmpty();
            });
        }
        assertThat(deliveries(aggregate)).as("skipped, not failed").containsExactly("PENDING/0");
        assertThat(worker.drain()).isEqualTo(1);
        assertThat(deliveries(aggregate)).containsExactly("DONE/0");

        assertThatThrownBy(() -> worker.pauseHandlerForThisTransaction(RecordingOutboxHandler.NAME))
                .as("a pause lasts as long as a transaction: there must be one")
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void theApplicationCannotRewriteAnEventNorWhichConsumerADeliveryIsFor() throws SQLException {
        UUID aggregate = UUID.randomUUID();
        publish(aggregate);
        try (Connection app = database.connectAsApp(); Statement statement = app.createStatement()) {
            for (String sql : List.of("UPDATE platform.outbox_event SET payload = '{}'", "DELETE FROM platform.outbox_event",
                    "UPDATE platform.outbox_delivery SET handler = 'other'", "DELETE FROM platform.outbox_delivery")) {
                assertThatThrownBy(() -> statement.execute(sql)).as(sql)
                        .isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo("42501"));
            }
        }
    }

    // --- helpers -----------------------------------------------------------------------------

    private UUID publish(UUID aggregate) {
        return transaction.execute(status -> publisher.publish(RecordingOutboxHandler.EVENT_TYPE, 1, "TEST", aggregate,
                Map.of("name", "test")));
    }

    /** "STATUS/attempts" of each delivery of the events of an aggregate, from a new connection. */
    private List<String> deliveries(UUID aggregate) throws SQLException {
        try (Connection app = database.connectAsApp();
                PreparedStatement query = app.prepareStatement("""
                        SELECT d.status || '/' || d.attempts FROM platform.outbox_delivery d
                        JOIN platform.outbox_event e ON e.id = d.event_id
                        WHERE e.aggregate_id = ? AND d.handler = ? ORDER BY d.id""")) {
            query.setObject(1, aggregate);
            query.setString(2, RecordingOutboxHandler.NAME);
            List<String> states = new ArrayList<>();
            try (ResultSet row = query.executeQuery()) {
                while (row.next()) {
                    states.add(row.getString(1));
                }
            }
            return states;
        }
    }

    private Optional<Instant> latestPendingDueTime() throws SQLException {
        try (Connection app = database.connectAsApp(); Statement statement = app.createStatement();
                ResultSet row = statement.executeQuery(
                        "SELECT max(next_attempt_at) FROM platform.outbox_delivery WHERE status = 'PENDING'")) {
            row.next();
            return Optional.ofNullable(row.getTimestamp(1)).map(Timestamp::toInstant);
        }
    }

    private String lastError(UUID aggregate) throws SQLException {
        try (Connection app = database.connectAsApp();
                PreparedStatement query = app.prepareStatement("""
                        SELECT d.last_error FROM platform.outbox_delivery d
                        JOIN platform.outbox_event e ON e.id = d.event_id WHERE e.aggregate_id = ?""")) {
            query.setObject(1, aggregate);
            try (ResultSet row = query.executeQuery()) {
                row.next();
                return row.getString(1);
            }
        }
    }

    private long count(String sql, UUID aggregate) throws SQLException {
        try (Connection app = database.connectAsApp(); PreparedStatement query = app.prepareStatement(sql)) {
            query.setObject(1, aggregate);
            try (ResultSet row = query.executeQuery()) {
                row.next();
                return row.getLong(1);
            }
        }
    }
}
