package io.github.gurmilansdev.bankingsim.support;

import static org.awaitility.Awaitility.await;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;

/**
 * Observes PostgreSQL sessions through {@code pg_stat_activity} (ADR-0013): it lets a test wait
 * until the code under test is really blocked on a lock the test holds, instead of sleeping and
 * hoping.
 *
 * <p>It connects as the application user, the same role as the sessions it watches: PostgreSQL
 * shows the wait state of a session only to its own role and to privileged ones.
 */
public final class PgActivity {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);

    private static final Duration POLL_INTERVAL = Duration.ofMillis(20);

    // pg_blocking_pids(pid): the sessions holding a lock that pid is waiting for.
    private static final String SESSIONS_BLOCKED_BY = """
            SELECT count(*)
            FROM pg_stat_activity
            WHERE wait_event_type = 'Lock' AND ? = ANY (pg_blocking_pids(pid))
            """;

    // Sessions of the application's pool (HikariCP sets this application_name) waiting for any lock.
    private static final String APPLICATION_SESSIONS_WAITING = """
            SELECT count(*)
            FROM pg_stat_activity
            WHERE wait_event_type = 'Lock' AND application_name = 'bankingsim-backend'
            """;

    private final TestDatabase database;

    public PgActivity(TestDatabase database) {
        this.database = database;
    }

    /** Waits until at least one session is waiting for a lock held by {@code holder}. */
    public void awaitBlockedBy(LockHolder holder) {
        awaitBlockedBy(holder, 1, DEFAULT_TIMEOUT);
    }

    /** Waits until {@code sessions} sessions are waiting for a lock held by {@code holder}. */
    public void awaitBlockedBy(LockHolder holder, int sessions, Duration timeout) {
        await("%d session(s) blocked by backend %d".formatted(sessions, holder.backendPid()))
                .atMost(timeout)
                .pollInterval(POLL_INTERVAL)
                .until(() -> sessionsBlockedBy(holder.backendPid()) >= sessions);
    }

    /**
     * Waits until {@code sessions} sessions of the application are waiting for a lock. With several
     * contenders for one row, PostgreSQL queues the second behind the first rather than behind the
     * holder, so {@link #awaitBlockedBy} would not count it.
     */
    public void awaitApplicationSessionsWaiting(int sessions) {
        await("%d application session(s) waiting for a lock".formatted(sessions))
                .atMost(DEFAULT_TIMEOUT)
                .pollInterval(POLL_INTERVAL)
                .until(() -> singleInt(APPLICATION_SESSIONS_WAITING) >= sessions);
    }

    private int singleInt(String sql) throws SQLException {
        try (Connection connection = database.connectAsApp();
                PreparedStatement statement = connection.prepareStatement(sql);
                ResultSet result = statement.executeQuery()) {
            result.next();
            return result.getInt(1);
        }
    }

    /** How many sessions are waiting, right now, for a lock held by the given backend. */
    public int sessionsBlockedBy(int backendPid) throws SQLException {
        try (Connection connection = database.connectAsApp();
                PreparedStatement statement = connection.prepareStatement(SESSIONS_BLOCKED_BY)) {
            statement.setInt(1, backendPid);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getInt(1);
            }
        }
    }
}
