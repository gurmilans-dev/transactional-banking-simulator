package io.github.gurmilansdev.bankingsim.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import org.awaitility.core.ConditionTimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The forced-interleaving tools on a real PostgreSQL: the order of events is the one the test
 * chooses, on every run. With no tables yet, an advisory lock plays the part of a row lock.
 */
@IntegrationTest
class InterleavingToolsIT {

    @Autowired
    private TestDatabase database;

    @Test
    void theTestDecidesWhenTheBlockedTransactionMayProceed() throws Exception {
        long key = ThreadLocalRandom.current().nextLong();
        PgActivity activity = new PgActivity(database);
        List<String> events = new CopyOnWriteArrayList<>();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
                LockHolder holder = LockHolder.advisoryLock(database, key)) {
            events.add("test holds the lock");

            Future<?> contender = executor.submit(() -> {
                takeAndReleaseAdvisoryLock(key);
                events.add("contender got the lock");
                return null;
            });

            activity.awaitBlockedBy(holder);
            events.add("contender seen waiting");
            assertThat(contender.isDone()).isFalse();

            holder.release();
            events.add("test released the lock");
            contender.get(10, TimeUnit.SECONDS);
        }

        assertThat(events).containsExactly("test holds the lock", "contender seen waiting",
                "test released the lock", "contender got the lock");
    }

    @Test
    void waitingForASessionThatIsNeverBlockedFailsInsteadOfPassing() throws Exception {
        PgActivity activity = new PgActivity(database);

        try (LockHolder holder = LockHolder.advisoryLock(database, ThreadLocalRandom.current().nextLong())) {
            assertThat(activity.sessionsBlockedBy(holder.backendPid())).isZero();
            assertThatThrownBy(() -> activity.awaitBlockedBy(holder, 1, Duration.ofMillis(300)))
                    .isInstanceOf(ConditionTimeoutException.class)
                    .hasMessageContaining("blocked by backend " + holder.backendPid());
        }
    }

    private void takeAndReleaseAdvisoryLock(long key) throws SQLException {
        try (Connection connection = database.connectAsApp(); Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("SELECT pg_advisory_xact_lock(" + key + ")");
            connection.commit();
        }
    }
}
