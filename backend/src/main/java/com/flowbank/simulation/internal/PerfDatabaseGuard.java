package com.flowbank.simulation.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * DI-31: the load-test data goes only into a database marked as a performance database. The mark is
 * a database-level setting, written once by {@code infra/perf} when its container is created:
 * <pre>ALTER DATABASE flowbank SET flowbank.environment = 'perf'</pre>
 * Every session of that database, the application's included, sees it as
 * {@code current_setting('flowbank.environment')}; the development database and the test containers
 * do not have it. Only a superuser or the owner of the database can set it, and the application is
 * neither, so the application cannot mark a database by itself.
 */
@Component
class PerfDatabaseGuard {

    static final String MARK = "perf";

    private final JdbcClient jdbc;

    PerfDatabaseGuard(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Throws, so the application does not start, unless the database carries the mark. */
    void requirePerfDatabase() {
        String mark = jdbc.sql("SELECT coalesce(current_setting('flowbank.environment', true), '')")
                .query(String.class)
                .single();
        if (!MARK.equals(mark)) {
            throw new IllegalStateException("Refusing to load test data: this database is not marked as a performance "
                    + "database (flowbank.environment = '" + mark + "', expected 'perf'). Use the database of infra/perf.");
        }
    }
}
