package io.github.gurmilansdev.bankingsim.ledger.persistence;

import java.sql.SQLException;

import org.jspecify.annotations.Nullable;

/** The PostgreSQL error code behind an exception, wherever it sits in the chain of causes. */
public final class SqlStates {

    public static final String LOCK_NOT_AVAILABLE = "55P03";

    public static final String QUERY_CANCELED = "57014";

    public static final String DEADLOCK_DETECTED = "40P01";

    private SqlStates() {
    }

    public static @Nullable String of(Throwable throwable) {
        for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return null;
    }
}
