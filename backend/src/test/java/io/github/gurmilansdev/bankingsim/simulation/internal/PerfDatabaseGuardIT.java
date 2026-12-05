package io.github.gurmilansdev.bankingsim.simulation.internal;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * DI-31: the load-test data goes only into a database marked as a performance database, and the
 * application cannot put the mark on a database by itself.
 */
@IntegrationTest
class PerfDatabaseGuardIT {

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TestDatabase database;

    @Test
    void anUnmarkedDatabaseIsRefused() {
        // The test database, like the development one, has no mark.
        assertThatThrownBy(() -> new PerfDatabaseGuard(jdbc).requirePerfDatabase())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not marked as a performance database");
    }

    @Test
    void aMarkedDatabaseIsAccepted() throws SQLException {
        // The mark as a session of a marked database sees it, on a dedicated connection: the
        // application's pool never carries the setting.
        try (Connection connection = database.connectAsApp(); Statement statement = connection.createStatement()) {
            statement.execute("SET bankingsim.environment = 'perf'");
            JdbcClient marked = JdbcClient.create(new SingleConnectionDataSource(connection, true));

            assertThatCode(() -> new PerfDatabaseGuard(marked).requirePerfDatabase()).doesNotThrowAnyException();
        }
    }

    @Test
    void theApplicationCannotMarkADatabase() throws SQLException {
        try (Connection connection = database.connectAsApp(); Statement statement = connection.createStatement()) {
            String name = connection.getCatalog();

            assertThatThrownBy(() -> statement.execute("ALTER DATABASE \"" + name + "\" SET bankingsim.environment = 'perf'"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("must be owner");
        }
    }
}
