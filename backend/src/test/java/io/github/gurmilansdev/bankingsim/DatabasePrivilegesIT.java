package io.github.gurmilansdev.bankingsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;

/**
 * What the two database users can and cannot do, proved with real statements.
 *
 * <p>The first test also proves that the test setup itself is honest (ADR-0013): if the
 * application connected with a more powerful user, it would fail. Statements expected to fail
 * run on dedicated connections, never on the application's pool, and every fixture created by
 * the owner is rolled back.
 */
@IntegrationTest
class DatabasePrivilegesIT {

    // SQLSTATE class 42, "insufficient_privilege": permission denied, must be owner, cannot set role.
    private static final String INSUFFICIENT_PRIVILEGE = "42501";
    // SQLSTATE class 01 is a warning, not an error: "privilege_not_granted".
    private static final String PRIVILEGE_NOT_GRANTED = "01007";

    private static final String NON_SYSTEM_SCHEMAS = "nspname !~ '^pg_' AND nspname <> 'information_schema'";

    @Autowired
    private DataSource applicationDataSource;

    @Autowired
    private TestDatabase database;

    @Test
    void theApplicationPoolConnectsAsBankingsimAppWithNoSpecialPower() throws SQLException {
        try (Connection pooled = applicationDataSource.getConnection()) {
            assertThat(values(pooled, "SELECT current_user")).containsExactly(TestDatabase.APP);
            assertThat(values(pooled, "SELECT session_user")).containsExactly(TestDatabase.APP);
            assertThat(values(pooled, """
                    SELECT rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls
                    FROM pg_roles WHERE rolname = current_user
                    """)).containsExactly("f");
            // Not a member of the owner role, directly or indirectly.
            assertThat(values(pooled, "SELECT pg_has_role(current_user, 'bankingsim_owner', 'MEMBER')"))
                    .containsExactly("f");
        }
    }

    @Test
    void neitherRoleHasPrivilegedAttributes() throws SQLException {
        try (Connection owner = database.connectAsOwner()) {
            assertThat(values(owner, """
                    SELECT rolname || ':' || (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
                    FROM pg_roles WHERE rolname IN ('bankingsim_owner', 'bankingsim_app')
                    ORDER BY rolname
                    """)).containsExactly("bankingsim_app:false", "bankingsim_owner:false");
        }
    }

    @Test
    void onTheDatabaseTheApplicationMayOnlyConnect() throws SQLException {
        try (Connection app = database.connectAsApp()) {
            assertThat(values(app, """
                    SELECT has_database_privilege(current_user, current_database(), 'CONNECT')
                        || ',' || has_database_privilege(current_user, current_database(), 'CREATE')
                        || ',' || has_database_privilege(current_user, current_database(), 'TEMPORARY')
                    """)).containsExactly("true,false,false");
            // A NULL ACL would mean "PostgreSQL defaults", which give CONNECT and TEMPORARY to PUBLIC:
            // aclexplode(NULL) returns no rows, so the NULL case must be excluded explicitly.
            assertThat(values(app, "SELECT datacl IS NOT NULL FROM pg_database WHERE datname = current_database()"))
                    .containsExactly("t");
            assertThat(values(app, """
                    SELECT a.privilege_type
                    FROM pg_database d, aclexplode(d.datacl) a
                    WHERE d.datname = current_database() AND a.grantee = 0
                    """)).as("privileges of PUBLIC on the database").isEmpty();
        }
    }

    @Test
    void theApplicationMayUseOnlyTheModuleSchemasAndPublic() throws SQLException {
        try (Connection app = database.connectAsApp()) {
            assertThat(values(app, "SELECT nspname FROM pg_namespace WHERE " + NON_SYSTEM_SCHEMAS
                    + " AND has_schema_privilege(current_user, oid, 'USAGE') ORDER BY nspname"))
                    .containsExactly("analytics", "audit", "identity", "ledger", "notifications", "platform", "public");
            assertThat(values(app, "SELECT nspname FROM pg_namespace WHERE " + NON_SYSTEM_SCHEMAS
                    + " AND has_schema_privilege(current_user, oid, 'CREATE')"))
                    .as("schemas where bankingsim_app may create objects").isEmpty();
        }
    }

    @ParameterizedTest(name = "in schema {0}")
    @ValueSource(strings = {"analytics", "audit", "identity", "ledger", "notifications", "platform", "public"})
    void theApplicationCannotCreateTables(String schema) throws SQLException {
        assertRefused("CREATE TABLE %s.intruder (id int)".formatted(schema));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forbiddenStatements")
    void theApplicationIsRefused(String action, String sql) throws SQLException {
        assertRefused(sql);
    }

    static Stream<Arguments> forbiddenStatements() {
        return Stream.of(
                arguments("create a table without a schema", "CREATE TABLE intruder (id int)"),
                arguments("create a temporary table", "CREATE TEMPORARY TABLE intruder (id int)"),
                arguments("create a schema", "CREATE SCHEMA intruder"),
                arguments("create a function", "CREATE FUNCTION ledger.intruder() RETURNS int LANGUAGE sql AS 'SELECT 1'"),
                arguments("rename a schema", "ALTER SCHEMA ledger RENAME TO ledger_old"),
                arguments("take ownership of a schema", "ALTER SCHEMA ledger OWNER TO bankingsim_app"),
                arguments("drop a schema", "DROP SCHEMA audit"),
                arguments("drop a schema with its content", "DROP SCHEMA audit CASCADE"),
                arguments("read the migration history", "SELECT count(*) FROM flyway.flyway_schema_history"),
                arguments("delete the migration history", "DELETE FROM flyway.flyway_schema_history"),
                arguments("grant itself access to the history schema", "GRANT USAGE ON SCHEMA flyway TO bankingsim_app"),
                arguments("become the owner (SET ROLE)", "SET ROLE bankingsim_owner"),
                arguments("become the owner (SET SESSION AUTHORIZATION)", "SET SESSION AUTHORIZATION bankingsim_owner"));
    }

    @Test
    void aGrantWithoutGrantOptionOnlyWarnsAndChangesNothing() throws SQLException {
        String aclBefore = schemaAcl("ledger");

        try (Connection app = database.connectAsApp(); Statement statement = app.createStatement()) {
            // bankingsim_app holds USAGE on ledger but not the right to pass it on: PostgreSQL does not
            // fail, it executes the command, grants nothing and attaches a warning.
            statement.execute("GRANT USAGE, CREATE ON SCHEMA ledger TO PUBLIC");

            // SQLWarning is an SQLException, hence also an Iterable<Throwable>: assert on its state.
            SQLWarning warning = statement.getWarnings();
            assertThat(warning == null ? null : warning.getSQLState())
                    .as("SQLState of the warning attached to the GRANT")
                    .isEqualTo(PRIVILEGE_NOT_GRANTED);
        }

        assertThat(schemaAcl("ledger")).isEqualTo(aclBefore);
        try (Connection owner = database.connectAsOwner()) {
            assertThat(values(owner, "SELECT has_schema_privilege('public', 'ledger', 'CREATE')")).containsExactly("f");
        }
    }

    @ParameterizedTest(name = "in schema {0}")
    @ValueSource(strings = {"analytics", "audit", "identity", "ledger", "notifications", "platform"})
    void theOwnerCanDoWhatMigrationsNeed(String schema) throws SQLException {
        try (Connection owner = database.connectAsOwner()) {
            owner.setAutoCommit(false);
            try (Statement statement = owner.createStatement()) {
                statement.execute("CREATE TABLE %s.owner_probe (id bigint PRIMARY KEY)".formatted(schema));
                statement.execute("CREATE SEQUENCE %s.owner_probe_seq".formatted(schema));
                statement.execute("GRANT SELECT, INSERT ON %s.owner_probe TO bankingsim_app".formatted(schema));
                statement.execute("CREATE SCHEMA owner_probe_schema");
            } finally {
                owner.rollback(); // PostgreSQL DDL is transactional: nothing above survives
            }
        }

        try (Connection owner = database.connectAsOwner()) {
            assertThat(values(owner, "SELECT to_regclass('%s.owner_probe') IS NULL".formatted(schema))).containsExactly("t");
            assertThat(values(owner, "SELECT count(*) FROM pg_namespace WHERE nspname = 'owner_probe_schema'"))
                    .containsExactly("0");
        }
    }

    private void assertRefused(String sql) throws SQLException {
        try (Connection app = database.connectAsApp(); Statement statement = app.createStatement()) {
            assertThatThrownBy(() -> statement.execute(sql))
                    .isInstanceOfSatisfying(SQLException.class, refused ->
                            assertThat(refused.getSQLState()).as(refused.getMessage()).isEqualTo(INSUFFICIENT_PRIVILEGE));
        }
    }

    private String schemaAcl(String schema) throws SQLException {
        try (Connection owner = database.connectAsOwner()) {
            return values(owner, "SELECT nspacl::text FROM pg_namespace WHERE nspname = '%s'".formatted(schema)).getFirst();
        }
    }

    private static List<String> values(Connection connection, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                values.add(rows.getString(1));
            }
        }
        return values;
    }
}
