package io.github.gurmilansdev.bankingsim.support;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * A lock held by the test on its own connection, inside an open transaction (ADR-0013, forced
 * interleavings): the test takes it, starts the code under test, waits until that code is blocked
 * on it ({@link PgActivity}), then releases it, so the dangerous order of events happens on every run.
 *
 * <p>The lock is released when the transaction ends: {@link #release()} rolls it back, and so does
 * {@link #close()}. Close it in a try-with-resources block, so a failing test releases it too.
 */
public final class LockHolder implements AutoCloseable {

    private final Connection connection;

    private final int backendPid;

    private LockHolder(Connection connection, String lockingSql) throws SQLException {
        this.connection = connection;
        try {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute(lockingSql);
            }
            this.backendPid = singleInt(connection, "SELECT pg_backend_pid()");
        }
        catch (SQLException | RuntimeException ex) {
            connection.close();
            throw ex;
        }
    }

    /** A transaction-level advisory lock on {@code key}, taken as the application user. */
    public static LockHolder advisoryLock(TestDatabase database, long key) throws SQLException {
        return new LockHolder(database.connectAsApp(), "SELECT pg_advisory_xact_lock(" + key + ")");
    }

    /** The transaction-level advisory lock of a text key, as {@code hashtextextended(key, 0)} hashes it. */
    public static LockHolder advisoryKeyLock(TestDatabase database, String key) throws SQLException {
        return new LockHolder(database.connectAsApp(),
                "SELECT pg_advisory_xact_lock(hashtextextended('" + key.replace("'", "''") + "', 0))");
    }

    /**
     * Row locks taken by a locking query, such as {@code SELECT … FOR UPDATE}, run as the
     * application user. The query is test code, never built from untrusted input.
     */
    public static LockHolder rowLocks(TestDatabase database, String lockingQuery) throws SQLException {
        return new LockHolder(database.connectAsApp(), lockingQuery);
    }

    /** The PostgreSQL process of this connection, as {@code pg_stat_activity} shows it. */
    public int backendPid() {
        return backendPid;
    }

    /** Runs one more statement in the same open transaction: part of the change the test simulates. */
    public void execute(String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /** Commits what the transaction did, then releases its locks: a concurrent change that wins. */
    public void commit() throws SQLException {
        connection.commit();
        connection.close();
    }

    /** Ends the transaction, releasing every lock it holds. */
    public void release() throws SQLException {
        if (!connection.isClosed()) {
            connection.rollback();
            connection.close();
        }
    }

    @Override
    public void close() throws SQLException {
        release();
    }

    private static int singleInt(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            result.next();
            return result.getInt(1);
        }
    }
}
