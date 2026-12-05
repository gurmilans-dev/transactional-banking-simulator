package io.github.gurmilansdev.bankingsim;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;

/**
 * No foreign key crosses a schema boundary (DI-06, architecture §8.2).
 *
 * <p>Each module owns exactly one schema, so "between modules" means "between schemas".
 * A foreign key inside a schema is allowed; one that references a table of another schema
 * is not. The check reads {@code pg_constraint}, so it covers every migration, present and
 * future, without listing tables.
 */
@IntegrationTest
class SchemaBoundariesIT {

    // Every foreign key whose table and referenced table live in different schemas.
    private static final String CROSS_SCHEMA_FOREIGN_KEYS_SQL = """
            SELECT fk.conname, from_ns.nspname, from_table.relname, to_ns.nspname, to_table.relname
            FROM pg_constraint fk
            JOIN pg_class from_table   ON from_table.oid = fk.conrelid
            JOIN pg_namespace from_ns  ON from_ns.oid = from_table.relnamespace
            JOIN pg_class to_table     ON to_table.oid = fk.confrelid
            JOIN pg_namespace to_ns    ON to_ns.oid = to_table.relnamespace
            WHERE fk.contype = 'f'
              AND from_ns.oid <> to_ns.oid
            ORDER BY from_ns.nspname, from_table.relname, fk.conname
            """;

    record CrossSchemaForeignKey(String name, String fromSchema, String fromTable, String toSchema, String toTable) {
    }

    @Autowired
    private TestDatabase database;

    @Test
    void noForeignKeyCrossesASchemaBoundary() throws SQLException {
        try (Connection owner = database.connectAsOwner()) {
            assertThat(crossSchemaForeignKeys(owner)).isEmpty();
        }
    }

    @Test
    void theCheckReportsAForeignKeyBetweenModulesButNotOneInsideAModule() throws SQLException {
        try (Connection owner = database.connectAsOwner()) {
            owner.setAutoCommit(false);
            try (Statement statement = owner.createStatement()) {
                statement.execute("CREATE TABLE ledger.boundary_probe_account (id bigint PRIMARY KEY)");
                // Allowed: both tables belong to the ledger module.
                statement.execute("""
                        CREATE TABLE ledger.boundary_probe_entry (
                            id bigint PRIMARY KEY,
                            account_id bigint CONSTRAINT boundary_probe_inside_module
                                REFERENCES ledger.boundary_probe_account (id))
                        """);
                // Forbidden: audit references a table of ledger.
                statement.execute("""
                        CREATE TABLE audit.boundary_probe_event (
                            id bigint PRIMARY KEY,
                            account_id bigint CONSTRAINT boundary_probe_between_modules
                                REFERENCES ledger.boundary_probe_account (id))
                        """);

                // Both constraints exist: the allowed one is ignored, not missing.
                assertThat(column(owner, """
                        SELECT conname FROM pg_constraint
                        WHERE contype = 'f' AND conname LIKE 'boundary_probe_%' ORDER BY 1
                        """))
                        .containsExactly("boundary_probe_between_modules", "boundary_probe_inside_module");

                // The same query as the ordinary check, inside the uncommitted transaction.
                assertThat(crossSchemaForeignKeys(owner)).containsExactly(new CrossSchemaForeignKey(
                        "boundary_probe_between_modules", "audit", "boundary_probe_event", "ledger", "boundary_probe_account"));
            } finally {
                owner.rollback(); // DDL is transactional in PostgreSQL: the three tables never existed for anyone else
            }
        }

        try (Connection owner = database.connectAsOwner()) {
            assertThat(column(owner, """
                    SELECT relname FROM pg_class WHERE relname LIKE 'boundary_probe_%'
                    UNION ALL
                    SELECT conname FROM pg_constraint WHERE conname LIKE 'boundary_probe_%'
                    """)).as("objects left behind by the probe").isEmpty();
            assertThat(crossSchemaForeignKeys(owner)).isEmpty();
        }
    }

    private static List<CrossSchemaForeignKey> crossSchemaForeignKeys(Connection connection) throws SQLException {
        List<CrossSchemaForeignKey> keys = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(CROSS_SCHEMA_FOREIGN_KEYS_SQL)) {
            while (rows.next()) {
                keys.add(new CrossSchemaForeignKey(rows.getString(1), rows.getString(2), rows.getString(3),
                        rows.getString(4), rows.getString(5)));
            }
        }
        return keys;
    }

    private static List<String> column(Connection connection, String sql) throws SQLException {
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
