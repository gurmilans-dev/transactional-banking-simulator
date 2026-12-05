package io.github.gurmilansdev.bankingsim.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/**
 * Coordinates of the throwaway test database, and dedicated connections to it.
 *
 * <p>The connections opened here never come from the application's pool: a test can run
 * statements that fail, change session state or hold locks without affecting the connections
 * the application uses. The caller closes them (try-with-resources).
 *
 * @param jdbcUrl URL of the {@code bankingsim} database inside the test container
 * @param ownerPassword password of {@code bankingsim_owner}, valid only inside the container
 * @param appPassword password of {@code bankingsim_app}, valid only inside the container
 */
public record TestDatabase(String jdbcUrl, String ownerPassword, String appPassword) {

    public static final String OWNER = "bankingsim_owner";
    public static final String APP = "bankingsim_app";

    /** Opens a new physical connection as {@code bankingsim_owner}, the user Flyway migrates with. */
    public Connection connectAsOwner() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, OWNER, ownerPassword);
    }

    /** Opens a new physical connection as {@code bankingsim_app}, the user the application runs with. */
    public Connection connectAsApp() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, APP, appPassword);
    }
}
